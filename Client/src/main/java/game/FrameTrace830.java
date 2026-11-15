package game;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Opt-in, allocation-free-per-frame timing capture of the existing 830 client loop.
 * Enable with -Ddiag.frameTrace=true. Timings include no GPU synchronization probes.
 */
public final class FrameTrace830 {
    private static final FrameTrace830 ACTIVE = Boolean.getBoolean("diag.frameTrace")
            ? new FrameTrace830() : null;
    private static final int CAPACITY = 8192;
    private final long[][] columns = new long[5][CAPACITY];
    private long samples;
    private long previousStart;
    private boolean saved;

    private FrameTrace830() {}

    public static boolean enabled() { return ACTIVE != null; }

    public static void sample(long start, long afterPace, long afterTicks,
                              long afterDraw, long afterCanvas) {
        if (ACTIVE == null) return;
        ACTIVE.capture(start, afterPace, afterTicks, afterDraw, afterCanvas);
    }

    private void capture(long start, long pace, long ticks, long draw, long canvas) {
        int index = (int) (samples % CAPACITY);
        columns[0][index] = previousStart == 0 ? 0 : Math.max(0L, start - previousStart);
        columns[1][index] = Math.max(0L, pace - start);
        columns[2][index] = Math.max(0L, ticks - pace);
        columns[3][index] = Math.max(0L, draw - ticks);
        columns[4][index] = Math.max(0L, canvas - draw);
        previousStart = start;
        samples++;
    }

    public static void finish() {
        if (ACTIVE != null) ACTIVE.write();
    }

    private synchronized void write() {
        if (saved) return;
        saved = true;
        if (samples == 0) return;
        Path output = Paths.get(".cache", "profiles", "rs830-frame-last.csv");
        try {
            Files.createDirectories(output.getParent());
            try (BufferedWriter writer = Files.newBufferedWriter(
                    output, StandardCharsets.UTF_8)) {
                writer.write("# frame-trace-v1 engine=matrix3-rs830 unit=ns");
                writer.newLine();
                writer.write("frame_interval_ns,pace_ns,simulation_ns,render_including_present_ns,canvas_ns");
                writer.newLine();
                long first = Math.max(0L, samples - CAPACITY);
                for (long n = first; n < samples; n++) {
                    int index = (int) (n % CAPACITY);
                    for (int column = 0; column < columns.length; column++) {
                        if (column != 0) writer.write(',');
                        writer.write(Long.toString(columns[column][index]));
                    }
                    writer.newLine();
                }
            }
            System.out.println("[RS830 FRAME TRACE] Saved " + Math.min(samples, CAPACITY)
                    + " frames to " + output.toAbsolutePath());
        } catch (IOException error) {
            System.err.println("[RS830 FRAME TRACE] Unable to save diagnostic: " + error);
        }
    }
}
