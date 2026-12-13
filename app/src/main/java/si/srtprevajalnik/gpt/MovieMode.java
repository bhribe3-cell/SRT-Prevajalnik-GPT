package si.srtprevajalnik.gpt;

import android.content.Intent;
import android.os.Bundle;

enum MovieMode {
    IMAGE("video_ocr"), SPEECH("video_speech"), YOUTUBE("video_youtube"), MEDIA("media_tools"), BURN("media_burn"), YOUTUBE_EXPORT("youtube_export"), VOICE("speech-studio"), UNBURN("unburn"), STUDIO("video-subtitle-studio"), STUDIO_BURN("video-subtitle-burn"), URL("url-video");

    final String directory;
    MovieMode(String directory) { this.directory = directory; }

    static MovieMode from(Bundle extras) {
        if (extras == null) return IMAGE;
        if (extras.containsKey("movieMode")) return valueOf(extras.getString("movieMode"));
        return extras.getBoolean("speech") ? SPEECH : IMAGE;
    }
    Intent put(Intent intent) { return intent.putExtra("movieMode", name()); }
    boolean usesAudio() { return this != IMAGE; }
}
