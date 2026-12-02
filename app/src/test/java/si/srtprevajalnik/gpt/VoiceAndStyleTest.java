package si.srtprevajalnik.gpt;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

public class VoiceAndStyleTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    @Test public void assStylesKeepOverlappingCuesUnicodeAndLineBreaks() {
        String srt="1\n00:00:00,005 --> 00:00:02,199\n<i>Čas je</i>\nš, ž\n\n2\n00:00:02,111 --> 00:00:02,115\n次\n";
        for(var style:SubtitleStyle.values()) {
            String ass=style.ass(srt);
            assertTrue(ass.contains("Style: Default,Liberation Sans,"+style.points+","));
            assertTrue(ass.contains("0:00:00.00,0:00:02.20"));
            assertTrue(ass.contains("{\\i1}Čas je{\\i0}\\Nš, ž"));
            assertTrue(ass.contains("0:00:02.11,0:00:02.12"));
        }
    }
    @Test public void recurringAccompanimentIsAttenuatedAndTransientSpeechBandSurvives() throws Exception {
        File input=folder.newFile(),output=folder.newFile();
        int n=24000*7+91; ByteBuffer raw=ByteBuffer.allocate(2*n).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<n;i++) {
            double b=Math.sin(i*2*Math.PI*180/24000)*4000;
            double foreground=(i>=71520 && i<72480)?Math.sin(i*2*Math.PI*2200/24000)*9000:0;
            raw.putShort((short)(b+foreground));
        }
        Files.write(input.toPath(),raw.array());List<Integer> progress=new ArrayList<>();
        SpeechBedFilter.separate(input,output,()->{},progress::add);
        assertEquals(input.length(),output.length());assertEquals(Integer.valueOf(100),progress.get(progress.size()-1));
        var samples=ByteBuffer.wrap(Files.readAllBytes(output.toPath())).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int music=0,voice=0;
        for(int i=24000;i<48000;i++)music=Math.max(music,Math.abs(samples.get(i)));
        for(int i=71520;i<72480;i++)voice=Math.max(voice,Math.abs(samples.get(i)));
        assertTrue("Background "+music,music<1800);assertTrue("Foreground "+voice,voice>4500);
        assertThrows(InterruptedException.class,()->SpeechBedFilter.separate(input,output,()->{throw new InterruptedException();},pct->{}));
    }
    @Test public void fitsFinalSyllableAndSplitsLongMultilingualTextWithoutDroppingWords() throws Exception {
        File input=folder.newFile(),output=folder.newFile();
        Files.write(input.toPath(),new byte[]{0,0,1,0,2,0,3,0,4,0,5,0});
        try(var out=new RandomAccessFile(output,"rw")) {out.seek(10);VoiceMix.copyCue(input,out,6,()->{});}
        assertEquals(16,output.length());assertEquals(5,Files.readAllBytes(output.toPath())[14]);
        String text="中文🎵".repeat(900);
        var pieces=SpeechSynthesis.split(text);
        assertEquals(text,String.join("",pieces));
        for(var piece:pieces)assertTrue(piece.codePointCount(0,piece.length())<=600);
    }
}
