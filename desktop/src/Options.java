package si.srtprevajalnik.gpt;
import java.nio.file.Path;
record Options(Task task,Path folder,String key,String model,String source,TargetLanguage target,
    boolean translate,String format,String audio,String container,int crf,SubtitleStyle size,
    String font,String color,int align,int border,boolean bold,boolean background,
    boolean sync,int shift,String voice,double speed,String area,int quality,int track) {
    boolean billable(){return task.speech()||task.tts()||task==Task.WHISPER||
        (task.translate()&&translate&&!source.equals(target.code));}
    @Override public String toString(){return task.name();}
}
