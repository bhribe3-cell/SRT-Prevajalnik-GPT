"""Build a desktop source set from the same Java used by Android. Fail on drift."""
from pathlib import Path
import subprocess as sp, shutil, os, hashlib, urllib.request
os.chdir(Path(__file__).parent)
root = Path('../app/src/main/java/si/srtprevajalnik/gpt')
out = Path('build/shared')
shutil.rmtree(out,ignore_errors=True)
out.mkdir(parents=True)
def source(cls):
    return (root/(cls+'.java')).read_text(encoding='utf-8')
def save(cls,s):
    (out/(cls+'.java')).write_text(s,encoding='utf-8')
def cut(s,a,b,replacement=''):
    start=s.index(a)
    return s[:start]+replacement+s[s.index(b,start+1):]
for cls in """CaptionText CaptionXml EbuStl SrtDocument SpeechTimeline SpeechTranscriptionEngine
    SpeechBedFilter VoiceMix SpeechSynthesis OpenAiSpeechTranscriber TimedSpeechEngine
    TimedSpeechTranscriber TargetLanguage SyncEngine TranslationEngine TruncatedTranslations
    VideoTimeline MediaSubtitleFiles SubtitleFiles DeadlineCall""".split():
    save(cls,source(cls))
# Replace the storage and presentation adapters. Keep Android's formats and network behaviour.
save('MediaCaptions',source('MediaCaptions').replace('import android.util.AtomicFile;','')
    .replace('new AtomicFile(checkpoint).openRead()', 'new FileInputStream(checkpoint)'))
save('MovieCaptions',source('MovieCaptions').replace('import android.text.TextUtils;','')
    .replace('TextUtils.htmlEncode(plain)', 'plain.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")'))
save('SyncSpeech', source('SyncSpeech').replace('SyncStore.read(', 'JobStore.readJson('))
save('SubtitleStyle',cut(cut(source('SubtitleStyle'),'import android','import java'),
    '    static SubtitleStyle selected','    static long millis'))
save('OpenAiTranslator',cut(source('OpenAiTranslator'),'    OpenAiTranslator track','    void estimate',
    '    OpenAiTranslator track(ApiUsage u) { usage=u; return this; }\n'))
s=cut(source('ApiUsage'),'import android','import java')
s=cut(s,'    static String selected','    static boolean supported')
save('ApiUsage',s[:s.index('    private final String model')]+s[s.index('    private static double estimateCost'):s.index('    void estimate')]+Path('usage.inc').read_text())
s=cut(source('PgsWriter'),'import android','import java')
s=cut(s,'        int w=width','        final int y=',Path('raster.inc').read_text())
s=s.replace('BitmapCaptions.Placement','Placement').replace('final class PgsWriter {',
    'final class PgsWriter { record Placement(double center,double bottom){}')
s=s.replace('bitmap.recycle()','bitmap.flush()').replace('rle(Bitmap image)','rle(java.awt.image.BufferedImage image)')
s=s.replace('image.getPixels(row,0,row.length,0,y,row.length,1)','image.getRGB(0,y,row.length,1,row,0,row.length)')
save('PgsWriter',s.replace('Color.alpha(row[i])','(row[i]>>>24)').replace('Color.red(row[i])','((row[i]>>>16)&255)'))
for file,path,sha in [
    ('json.jar','org/json/json/20240303/json-20240303.jar','3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed'),
    ('flatlaf.jar','com/formdev/flatlaf/3.6.1/flatlaf-3.6.1.jar','687be33e1e3eface1681fd194732d16e008126a47b6116b4301e7070c918c4c9')]:
    p=Path('build')/file
    if not p.exists(): urllib.request.urlretrieve('https://repo.maven.apache.org/maven2/'+path,p)
    if hashlib.sha256(p.read_bytes()).hexdigest()!=sha: raise ValueError(file)
classes=Path('build/classes')
shutil.rmtree(classes,ignore_errors=True)
files=[str(f) for d in [out,Path('src'),Path('test')] for f in d.glob('*.java')]
sp.run(['javac','--release','21','-encoding','UTF-8','-d',str(classes),'-cp','build/*',*files],check=True)
sp.run(['jar','--create','--file','build/desktop.jar','-C',str(classes),'.'],check=True)
