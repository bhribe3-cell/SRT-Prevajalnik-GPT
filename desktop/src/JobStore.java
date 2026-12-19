package si.srtprevajalnik.gpt;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

final class JobStore {
    static final int MAX_FILES=30;
    static org.json.JSONObject readJson(File file)throws IOException{return new org.json.JSONObject(Files.readString(file.toPath()));}
    static String read(InputStream stream)throws IOException{
        try(stream){return new String(stream.readAllBytes(),StandardCharsets.UTF_8);}
    }
    static void write(File file,String data)throws IOException{
        Path p=file.toPath(),tmp=Files.createTempFile(p.toAbsolutePath().getParent(),"srt-", ".tmp");
        try{
            Files.writeString(tmp,data);
            Files.move(tmp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{ Files.deleteIfExists(tmp); }
    }
}
