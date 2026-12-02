package si.srtprevajalnik.gpt;

import java.util.*;

final class MediaSubtitleFiles {
    static final List<String> FORMATS = List.of("SRT", "VTT", "TXT", "ASS");
    private static long time(String stamp) {
        String[] parts = stamp.split("[:,.]");
        return ((Long.parseLong(parts[0]) * 60 + Integer.parseInt(parts[1])) * 60 + Integer.parseInt(parts[2])) * 1000 + Integer.parseInt(parts[3]);
    }
    static String render(String source, String format) {
        if (format.equals("ASS")) return SubtitleStyle.NORMAL.ass(source);
        if (!FORMATS.contains(format)) throw new IllegalArgumentException("Neznana oblika podnapisov.");
        var doc = SrtDocument.parse(source);
        StringBuilder out = new StringBuilder(format.equals("VTT") ? "WEBVTT\n\n" : "");
        long previous = 0;
        int n = 0;
        for (var cue : doc.cues) {
            String[] t = cue.timing().split("\\s+");
            long begin = time(t[0]), end = time(t[2]);
            if (begin < previous || end <= begin) throw new IllegalArgumentException("Pri podnapisu " + cue.number() + " preveri trajanje in prekrivanje časov.");
            previous = end;
            if (format.equals("SRT")) out.append(++n).append('\n').append(t[0].replace('.', ',')).append(" --> ").append(t[2].replace('.', ',')).append('\n');
            if (format.equals("VTT")) out.append(t[0].replace(',', '.')).append(" --> ").append(t[2].replace(',', '.')).append('\n');
            for (var line : cue.lines()) {
                String text = line.source();
                if (format.equals("VTT")) text = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
                out.append(text).append('\n');
            }
            if (!format.equals("TXT")) out.append('\n');
        }
        return out.toString();
    }
}
