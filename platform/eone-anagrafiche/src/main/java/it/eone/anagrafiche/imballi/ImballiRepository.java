package it.eone.anagrafiche.imballi;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Archivio dell'anagrafica imballi, per societa'. */
public interface ImballiRepository {

    List<Collo> colli(String societa);

    Optional<Collo> collo(String societa, String codice);

    void salva(String societa, Collo c);

    /** Falso se non c'era. Rifiuta (ImballiException) se una regola lo usa. */
    boolean eliminaCollo(String societa, String codice);

    List<Supporto> supporti(String societa);

    Optional<Supporto> supporto(String societa, String codice);

    void salva(String societa, Supporto s);

    boolean eliminaSupporto(String societa, String codice);

    List<RegolaImballo> regole(String societa);

    /** Regole candidate per una ricerca: tutte quelle di quel materiale o di quel gruppo merci (con o senza cliente). */
    List<RegolaImballo> candidate(String societa, String materiale, String gruppoMerci);

    /** Inserisce (id null) o aggiorna; restituisce la regola con l'id. Rifiuta un "chi" gia' presente. */
    RegolaImballo salva(String societa, RegolaImballo r);

    boolean eliminaRegola(String societa, long id);

    /** Archivio in memoria, per i test e per provare la webapp senza database. */
    static ImballiRepository inMemoria() {
        return new InMemoria();
    }

    final class InMemoria implements ImballiRepository {
        private final Map<String, Collo> colli = new ConcurrentHashMap<>();
        private final Map<String, Supporto> supporti = new ConcurrentHashMap<>();
        private final Map<Long, RegolaImballo> regole = new ConcurrentHashMap<>();
        private final Map<Long, String> societaRegola = new ConcurrentHashMap<>();
        private final AtomicLong seq = new AtomicLong();

        private static String k(String societa, String codice) {
            return societa + "|" + codice;
        }

        private <T> List<T> di(String societa, Map<String, T> m, java.util.function.Function<T, String> codice) {
            return m.entrySet().stream().filter(e -> e.getKey().startsWith(societa + "|")).map(Map.Entry::getValue)
                    .sorted(java.util.Comparator.comparing(codice)).toList();
        }

        @Override public List<Collo> colli(String societa) { return di(societa, colli, Collo::codice); }
        @Override public Optional<Collo> collo(String societa, String codice) {
            return Optional.ofNullable(colli.get(k(societa, Codici.imballo(codice))));
        }
        @Override public void salva(String societa, Collo c) { colli.put(k(societa, c.codice()), c); }
        @Override public boolean eliminaCollo(String societa, String codice) {
            String c = Codici.imballo(codice);
            if (regole(societa).stream().anyMatch(r -> r.collo().equals(c))) {
                throw new ImballiException("Il collo " + c + " e' usato da almeno una regola: toglierlo prima dalle regole");
            }
            return colli.remove(k(societa, c)) != null;
        }
        @Override public List<Supporto> supporti(String societa) { return di(societa, supporti, Supporto::codice); }
        @Override public Optional<Supporto> supporto(String societa, String codice) {
            return Optional.ofNullable(supporti.get(k(societa, Codici.imballo(codice))));
        }
        @Override public void salva(String societa, Supporto s) { supporti.put(k(societa, s.codice()), s); }
        @Override public boolean eliminaSupporto(String societa, String codice) {
            String c = Codici.imballo(codice);
            if (regole(societa).stream().anyMatch(r -> c.equals(r.supporto()))) {
                throw new ImballiException("Il supporto " + c + " e' usato da almeno una regola: toglierlo prima dalle regole");
            }
            return supporti.remove(k(societa, c)) != null;
        }
        @Override public List<RegolaImballo> regole(String societa) {
            List<RegolaImballo> out = new ArrayList<>();
            regole.forEach((id, r) -> { if (societa.equals(societaRegola.get(id))) out.add(r); });
            out.sort(java.util.Comparator.comparing((RegolaImballo r) -> r.id()));
            return out;
        }
        @Override public List<RegolaImballo> candidate(String societa, String materiale, String gruppoMerci) {
            String m = Codici.norma(materiale), g = Codici.norma(gruppoMerci);
            return regole(societa).stream().filter(r -> (m != null && m.equals(r.materiale()))
                    || (g != null && g.equals(r.gruppoMerci()))).toList();
        }
        @Override public synchronized RegolaImballo salva(String societa, RegolaImballo r) {
            for (RegolaImballo o : regole(societa)) {
                if (o.stessoChi(r) && !o.id().equals(r.id())) {
                    throw new ImballiException("Esiste gia' una regola per " + descrivi(r));
                }
            }
            RegolaImballo s = r.id() == null ? r.conId(seq.incrementAndGet()) : r;
            regole.put(s.id(), s);
            societaRegola.put(s.id(), societa);
            return s;
        }
        @Override public boolean eliminaRegola(String societa, long id) {
            if (!societa.equals(societaRegola.get(id))) return false;
            societaRegola.remove(id);
            return regole.remove(id) != null;
        }
    }

    /** "cliente 1000076, materiale A62915" e simili, per i messaggi. */
    static String descrivi(RegolaImballo r) {
        List<String> p = new ArrayList<>();
        if (r.cliente() != null) p.add("cliente " + r.cliente());
        if (r.materiale() != null) p.add("materiale " + r.materiale());
        if (r.gruppoMerci() != null) p.add("gruppo merci " + r.gruppoMerci());
        return String.join(", ", p);
    }
}
