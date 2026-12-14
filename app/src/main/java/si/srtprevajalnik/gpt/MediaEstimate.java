package si.srtprevajalnik.gpt;

import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.view.View;
import android.widget.TextView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Estimate speech volume from duration. Never copy a movie just to display a price. */
final class MediaEstimate implements View.OnAttachStateChangeListener {
    private static final ExecutorService READER = Executors.newSingleThreadExecutor();
    private final TextView label;
    private final MovieMode module;
    private List<String> selection;
    private Future<?> pending;
    private long lines;

    MediaEstimate(TextView label, MovieMode module) {
        this.label = label;
        this.module = module;
        label.addOnAttachStateChangeListener(this);
    }

    void single(String uri, boolean translate) {
        label.setVisibility(translate ? View.VISIBLE : View.GONE);
        if (translate) show(uri.isEmpty() ? List.of() : List.of(uri));
    }

    void show(List<String> files) {
        if (!files.equals(selection)) {
            if (pending != null) pending.cancel(true);
            selection = files;
            lines = files.isEmpty() ? 0 : -1;
            if (!files.isEmpty()) pending = READER.submit(() -> readDuration(files));
        }
        ApiUsage.show(label,module.directory,lines,files.size());
    }

    private void readDuration(List<String> files) {
        long count = 0;
        for (String file : files) {
            if (Thread.currentThread().isInterrupted()) return;
            try (var metadata = new MediaMetadataRetriever()) {
                metadata.setDataSource(label.getContext().getApplicationContext(),Uri.parse(file));
                long ms = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                if (ms <= 0) return;
                count += ApiUsage.linesFromDuration(ms);
            } catch (Exception unknown) {
                // A non-seekable provider can still be processed by the normal streaming path.
                return;
            }
        }
        long result = count;
        label.post(() -> {
            if (selection == files) lines = result;
        });
    }

    @Override public void onViewAttachedToWindow(View view) {}
    @Override public void onViewDetachedFromWindow(View view) {
        if (pending != null) pending.cancel(true);
        selection = null;
    }
}
