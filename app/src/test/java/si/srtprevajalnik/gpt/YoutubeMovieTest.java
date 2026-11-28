package si.srtprevajalnik.gpt;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class YoutubeMovieTest {
    @Test public void normalizesOneVideoAndDropsPlaylistAndSharingParameters() {
        for (String url : List.of("https://youtu.be/Aabc_456-90?si=x",
            "https://m.youtube.com/watch?list=PLone&v=Aabc_456-90&t=1",
            "https://www.youtube.com/shorts/Aabc_456-90",
            "https://youtube.com/live/Aabc_456-90")) {
            assertEquals("https://www.youtube.com/watch?v=Aabc_456-90", YoutubeMovie.link(YoutubeMovie.videoId(url)));
        }
    }
    @Test public void rejectsNonVideoInputs() {
        for (String url : List.of("https://youtube.com/playlist?list=a", "https://notyoutube.com/watch?v=Aabc_456-90",
            "https://youtube.com/watch?v=short", "https://youtube.com@other.example/watch?v=Aabc_456-90",
            "--output /tmp/foo", "https://youtu.be/Aabc_456-90/extra")) {
            assertThrows(IllegalArgumentException.class, () -> YoutubeMovie.videoId(url));
        }
    }
}
