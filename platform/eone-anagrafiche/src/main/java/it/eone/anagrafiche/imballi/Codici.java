package it.eone.anagrafiche.imballi;

/**
 * Codici come nell'ERP: senza spazi, in maiuscolo, senza zeri iniziali se tutti numerici (cliente 0001000076 =
 * 1000076). Codici di materiale, cliente e gruppo merci sono maiuscoli anche in SAP.
 */
final class Codici {

    private Codici() {
    }

    /** Null o vuoto -> null. */
    static String norma(String codice) {
        if (codice == null) return null;
        String t = codice.trim();
        if (t.isEmpty()) return null;
        if (t.chars().allMatch(Character::isDigit)) {
            t = t.replaceFirst("^0+(?=.)", "");
        }
        return t.toUpperCase(java.util.Locale.ROOT);
    }

    /** Codice di collo o supporto: maiuscolo, senza spazi ai lati. */
    static String imballo(String codice) {
        return norma(codice);
    }
}
