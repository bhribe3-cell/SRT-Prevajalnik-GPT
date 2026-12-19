package si.srtprevajalnik.gpt;

enum Task {
    TRANSLATE(0,"Prevedi podnapise"), CONVERT(0,"Pretvorba podnapisov"),
    OFFSET(0,"Časovni zamik (ms)"), SYNC(0,"Samodejno sinhroniziraj"), WHISPER(0,"Napredna · Whisper AI"),
    REFERENCE(0,"Sinhronizacija z drugimi podnapisi"),
    AUDIO(1,"Video v zvok"), CAPTIONS(1,"Zvok v podnapise"), VIDEO(1,"Govor iz filma"),
    GET(2,"Pridobi video"), URL_AUDIO(2,"Video v zvok"), URL_TEXT(2,"Govor iz filma"), URL_SUB(2,"Pridobi podnapise"),
    YT(3,"Pridobi video"), YT_AUDIO(3,"Video v zvok"), YT_TEXT(3,"Govor iz filma"), YT_SUB(3,"Pridobi podnapise"),
    CLEAN_VOICE(4,"Samo izvirni govor brez glasbe"), SPEAK(4,"Samo prevedeni govor"),
    TIMED(4,"Časovno usklajen govor"), DUB(4,"Sinhroniziran video"), TRANSCRIPT(4,"Podnapisi"),
    BURN(5,"Zapeči podnapise v video"), STRIP(5,"Odstrani ločene sledi brez izgube kakovosti"),
    DETECT(5,"Samodejno odstrani podnapise"), EXTRACT(5,"Pridobi podnapise"), OCR(5,"Prepoznaj besedilo v sliki"),
    REMOVE(5,"Odstrani zapečene podnapise"), BOTH(5,"Pridobi in odstrani podnapise");
    final int module;
    final String label;
    Task(int module,String label){this.module=module;this.label=label;}
    public String toString(){return Ui.t(label);}
    boolean web(){return module==2||module==3;}
    boolean pair(){return this==SYNC||this==WHISPER||this==REFERENCE||this==BURN;}
    boolean audio(){return this==AUDIO||this==URL_AUDIO||this==YT_AUDIO||this==CLEAN_VOICE||this==SPEAK||this==TIMED;}
    boolean speech(){return this==VIDEO||this==CAPTIONS||this==TRANSCRIPT||this==URL_TEXT||this==YT_TEXT;}
    boolean tts(){return this==DUB||this==TIMED||this==SPEAK;}
    boolean captions(){return module==0||speech()||this==EXTRACT||this==OCR||this==BOTH||this==URL_SUB||this==YT_SUB;}
    boolean translate(){return captions()&&(module!=0||this==TRANSLATE);}
    boolean repair(){return this==REMOVE||this==BOTH||this==DETECT;}
    boolean video(){return (!captions()&&!audio())||this==BOTH;}
}
