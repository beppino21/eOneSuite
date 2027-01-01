package it.eone.vendite.connector.s4public;

import it.eone.connector.s4public.S4Exception;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.WriteResult;
import it.eone.vendite.core.porte.EsitoScrittura;
import it.eone.vendite.core.porte.LetturaOrdine;
import it.eone.vendite.core.porte.OrdineDaCreare;
import it.eone.vendite.core.porte.OrdiniVendita;
import it.eone.vendite.core.porte.Ricerca;
import it.eone.vendite.core.prezzi.ComponentePrezzo;
import it.eone.vendite.core.prezzi.TipoComponente;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static it.eone.connector.s4public.S4System.enc;
import static it.eone.connector.s4public.S4System.lit;
import static it.eone.connector.s4public.S4System.text;

/**
 * Ordini di vendita su S/4HANA Cloud Public con {@code API_SALES_ORDER_SRV} (V2), sopra {@link S4System}.
 *
 * <p>Creazione con inserimento profondo (testata, posizioni, condizioni): una sola POST, quindi l'ordine nasce intero
 * o non nasce. Il prezzo si scrive secondo la strategia dell'installazione (S18). L'id del carrello va nel campo di
 * estensione configurato ed e' la chiave della ricerca che rende sicuro il nuovo tentativo dopo un esito incerto
 * (S17).</p>
 *
 * <p><b>Stato:</b> forma della richiesta da confermare con lo spike 4 ({@code ProvaSpike4}): segno delle
 * percentuali, unita' di misura, valuta, calcolo delle percentuali in cascata nello schema prezzi.</p>
 */
public final class OrdiniVenditaS4Public implements OrdiniVendita {

    static final String SO = "/sap/opu/odata/sap/API_SALES_ORDER_SRV/";

    private final S4System s4;
    private final ConfigurazioneS4Vendite conf;

    public OrdiniVenditaS4Public(S4System s4, ConfigurazioneS4Vendite conf) {
        this.s4 = Objects.requireNonNull(s4, "s4");
        this.conf = Objects.requireNonNull(conf, "conf");
    }

    @Override
    public EsitoScrittura crea(OrdineDaCreare ordine) {
        Map<String, Object> corpo;
        try {
            corpo = corpo(ordine);
        } catch (IllegalArgumentException e) {
            // errore di configurazione o di dati: niente e' partito, ritentare uguale non serve
            return new EsitoScrittura.Respinto(e.getMessage());
        }
        WriteResult r = s4.post(SO + "A_SalesOrder", corpo);
        return switch (r.outcome()) {
            case DONE -> {
                String numero = text(r.data(), "SalesOrder");
                yield numero == null || numero.isBlank()
                        ? new EsitoScrittura.Incerto("SAP ha risposto " + r.status() + " senza numero d'ordine: cercare per id esterno")
                        : new EsitoScrittura.Fatto(numero);
            }
            case REJECTED -> new EsitoScrittura.Respinto(r.message());
            case UNCERTAIN -> new EsitoScrittura.Incerto(r.message());
        };
    }

    @Override
    public Ricerca cercaPerIdEsterno(String societa, String idEsterno) {
        String filtro = conf.campoIdEsterno() + " eq " + lit(chiave(idEsterno));
        List<Map<String, Object>> trovati;
        try {
            trovati = s4.getCollection(SO + "A_SalesOrder?$format=json&$select=SalesOrder&$top=2&$filter=" + enc(filtro));
        } catch (S4Exception e) {
            return new Ricerca.Incerta(e.getMessage());
        }
        return switch (trovati.size()) {
            case 0 -> new Ricerca.NonTrovato();
            case 1 -> new Ricerca.Trovato(text(trovati.get(0), "SalesOrder"));
            default -> new Ricerca.Incerta("Piu' ordini con " + conf.campoIdEsterno() + " = " + idEsterno
                    + ": ordine duplicato da verificare in SAP");
        };
    }

    /**
     * L'id come si scrive e si cerca in SAP: in maiuscolo, perche' un campo di estensione di tipo testo puo' essere
     * convertito in maiuscolo da SAP e la ricerca con le minuscole non troverebbe l'ordine. Per un UUID e' lo stesso id.
     */
    static String chiave(String idEsterno) {
        return idEsterno.trim().toUpperCase(Locale.ROOT);
    }

    /** Netto delle posizioni ({@code NetAmount} di {@code A_SalesOrderItem}), per il confronto con la suite (S18). */
    @Override
    public LetturaOrdine leggi(String societa, String numero) {
        List<Map<String, Object>> righe;
        try {
            righe = s4.getCollection(SO + "A_SalesOrderItem?$format=json&$select=SalesOrderItem,NetAmount,TransactionCurrency"
                    + "&$filter=" + enc("SalesOrder eq " + lit(numero)));
        } catch (S4Exception e) {
            return new LetturaOrdine.NonLetto(e.getMessage());
        }
        if (righe.isEmpty()) {
            return new LetturaOrdine.NonLetto("Ordine " + numero + " senza posizioni o inesistente in " + s4.name());
        }
        List<LetturaOrdine.PosizioneLetta> posizioni = new ArrayList<>();
        for (Map<String, Object> r : righe) {
            BigDecimal netto = S4System.decimal(r.get("NetAmount"));
            String pos = text(r, "SalesOrderItem");
            if (netto == null || pos == null || pos.isBlank()) {
                return new LetturaOrdine.NonLetto("Posizione dell'ordine " + numero + " senza numero o netto: " + r);
            }
            posizioni.add(new LetturaOrdine.PosizioneLetta(Integer.parseInt(pos.trim()), netto,
                    text(r, "TransactionCurrency")));
        }
        return new LetturaOrdine.Letto(posizioni);
    }

    // ================================================================== corpo della richiesta

    Map<String, Object> corpo(OrdineDaCreare o) {
        if (o.posizioni().isEmpty()) {
            throw new IllegalArgumentException("Ordine " + o.idEsterno() + " senza posizioni");
        }
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("SalesOrderType", conf.tipoOrdine());
        t.put("SalesOrganization", conf.organizzazione());
        t.put("DistributionChannel", conf.canale());
        t.put("OrganizationDivision", conf.settore());
        t.put("SoldToParty", o.cliente());
        t.put(conf.campoIdEsterno(), chiave(o.idEsterno()));
        List<Map<String, Object>> posizioni = new ArrayList<>();
        for (OrdineDaCreare.Posizione p : o.posizioni()) {
            posizioni.add(posizione(o, p));
        }
        t.put("to_Item", Map.of("results", posizioni));
        return t;
    }

    private Map<String, Object> posizione(OrdineDaCreare o, OrdineDaCreare.Posizione p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("SalesOrderItem", String.valueOf(p.numero()));
        m.put("Material", p.materiale());
        m.put("RequestedQuantity", p.quantita().toPlainString());
        m.put("RequestedQuantityUnit", p.unitaBase());
        List<Map<String, Object>> condizioni = new ArrayList<>();
        if (conf.strategia() == ConfigurazioneS4Vendite.Strategia.COMPONENTI) {
            for (ComponentePrezzo c : p.componenti()) {
                condizioni.add(condizione(o, p, c));
            }
        } else {
            condizioni.add(prezzo(conf.condizioneNetto(), p.nettoUnitario().toPlainString(), o.valuta()));
            if (conf.idTesto() != null) {
                m.put("to_Text", Map.of("results", List.of(Map.of(
                        "Language", conf.lingua(), "LongTextID", conf.idTesto(), "LongText", derivazione(p)))));
            }
        }
        m.put("to_PricingElement", Map.of("results", condizioni));
        return m;
    }

    private Map<String, Object> condizione(OrdineDaCreare o, OrdineDaCreare.Posizione p, ComponentePrezzo c) {
        String tipo = conf.condizioni().get(c.codice());
        if (tipo == null) {
            throw new IllegalArgumentException("Configurazione: il componente " + c.codice() + " della posizione "
                    + p.numero() + " non ha una condizione SAP (" + ConfigurazioneS4Vendite.PREFISSO + "condizione."
                    + c.codice() + ")");
        }
        return switch (c.tipo()) {
            case PREZZO, IMPORTO -> prezzo(tipo, c.valore().toPlainString(), o.valuta());
            case PERCENTUALE -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ConditionType", tipo);
                m.put("ConditionRateValue", c.valore().toPlainString());   // con segno: negativa = sconto
                yield m;
            }
        };
    }

    private static Map<String, Object> prezzo(String tipo, String valore, String valuta) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ConditionType", tipo);
        m.put("ConditionRateValue", valore);
        m.put("ConditionCurrency", valuta);
        return m;
    }

    static String derivazione(OrdineDaCreare.Posizione p) {
        StringBuilder sb = new StringBuilder();
        for (ComponentePrezzo c : p.componenti()) {
            if (!sb.isEmpty()) sb.append("; ");
            sb.append(c.descrizione() == null || c.descrizione().isBlank() ? c.codice() : c.descrizione())
                    .append(' ').append(c.valore().toPlainString()).append(c.tipo() == TipoComponente.PERCENTUALE ? "%" : "");
        }
        return sb.append("; netto ").append(p.nettoUnitario().toPlainString()).toString();
    }
}
