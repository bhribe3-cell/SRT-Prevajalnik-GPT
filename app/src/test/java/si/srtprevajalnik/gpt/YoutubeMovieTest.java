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
    @Test public void downloaderReportsReasonWithoutPublishingMediaUrls() {
        assertTrue(YoutubeMovie.downloadError("WARNING: other warning\nERROR: HTTP Error 403: Forbidden").contains("403"));
        assertTrue(YoutubeMovie.downloadError("ERROR: [Errno 28] No space left on device").contains("prostora"));
        assertTrue(YoutubeMovie.downloadError("ERROR: Private video. Sign in").contains("prijavo"));
        String message = YoutubeMovie.downloadError("ERROR: could not download https://example.org/media?secret=abc");
        assertTrue(message.contains("could not download")); assertFalse(message.contains("secret"));
    }
    @Test public void bothSingleFileAndAdaptiveInputsEndInMp4() {
        var request = YoutubeMovie.downloadRequest("https://youtu.be/Aabc_456-90", new java.io.File("folder"));
        assertTrue(request.getOption("-f").endsWith("/bestvideo+bestaudio/best"));
        assertEquals("mp4", request.getOption("--remux-video"));
        assertEquals("mp4", request.getOption("--merge-output-format"));
        assertTrue(request.getOption("-o").endsWith("film.%(ext)s"));
    }
    @Test public void rejectsNonVideoInputs() {
        for (String url : List.of("https://youtube.com/playlist?list=a", "https://notyoutube.com/watch?v=Aabc_456-90",
            "https://youtube.com/watch?v=short", "https://youtube.com@other.example/watch?v=Aabc_456-90",
            "--output /tmp/foo", "https://youtu.be/Aabc_456-90/extra")) {
            assertThrows(IllegalArgumentException.class, () -> YoutubeMovie.videoId(url));
        }
    }
}
