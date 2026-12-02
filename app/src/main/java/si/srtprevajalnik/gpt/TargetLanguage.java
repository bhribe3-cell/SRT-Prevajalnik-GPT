package si.srtprevajalnik.gpt;

enum TargetLanguage {
    SLOVENIAN("sl", "Slovenščina", "Slovenian"),
    ENGLISH("en", "Angleščina", "English"),
    CROATIAN("hr", "Hrvaščina", "Croatian"),
    SERBIAN("sr", "Srbščina", "Serbian"),
    GERMAN("de", "Nemščina", "German"),
    FRENCH("fr", "Francoščina", "French"), SPANISH("es", "Španščina", "Spanish"),
    CATALAN("ca", "Katalonščina", "Catalan"),
    ITALIAN("it", "Italijanščina", "Italian"), BOSNIAN("bs", "Bosanščina", "Bosnian"),
    RUSSIAN("ru", "Ruščina", "Russian"), UKRAINIAN("uk", "Ukrajinščina", "Ukrainian"),
    CHINESE("zh", "Kitajščina", "Chinese");

    final String code, display, prompt;
    TargetLanguage(String code, String display, String prompt) { this.code = code; this.display = display; this.prompt = prompt; }
    static TargetLanguage fromCode(String code) {
        for (TargetLanguage language : values()) if (language.code.equals(code)) return language;
        throw new IllegalArgumentException("Nepodprt ciljni jezik: " + code);
    }
    static String sourceCode(String code) { return "auto".equals(code) ? code : fromCode(code).code; }
    static String pair(String source, String target) {
        return ("auto".equals(source) ? Ui.t("Samodejno") : fromCode(source).toString()) + " → " + fromCode(target).toString();
    }
    @Override public String toString() { return Ui.t(display); }
}
