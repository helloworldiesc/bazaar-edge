package dev.bazaaredge.engine;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * What the bazaar has been doing, built up by polling while the game runs. The API only gives "right now", so this is
 * where the extra knowledge comes from:
 *   - undercuts per hour: how often someone outbids the top buy order / undercuts the top sell offer. This decides how
 *     long your order stays first in line, which is most of what decides how fast it fills.
 *   - recent normal prices (median of the last few hours), to spot pumps and crashes.
 *   - volatility, to price in the risk of holding an item while your order waits.
 *
 * Storage is one slot per minute for the last {@link #MINUTES} minutes, per product, in primitive arrays.
 */
public final class History {
    public static final int MINUTES = 6 * 60;
    private static final int VERSION = 1;

    static final class Series {
        final float[] bid = new float[MINUTES];
        final float[] ask = new float[MINUTES];
        final short[] bidUp = new short[MINUTES];    // times the top buy order was outbid in that minute
        final short[] askDown = new short[MINUTES];  // times the top sell offer was undercut in that minute
        final long[] minute = new long[MINUTES];     // which absolute minute the slot holds (0 = empty)
        double lastBid, lastAsk;

        int slot(long m) {
            int i = (int) Math.floorMod(m, (long) MINUTES);
            if (minute[i] != m) { minute[i] = m; bid[i] = 0; ask[i] = 0; bidUp[i] = 0; askDown[i] = 0; }
            return i;
        }
    }

    private final Map<String, Series> series = new HashMap<>();
    private long firstMinute = Long.MAX_VALUE;
    private long lastMinute = 0;

    /** Feed one snapshot. Call on every poll (every ~20 s); repeated snapshots of the same data are ignored. */
    public synchronized void add(Market m) {
        long min = m.lastUpdated / 60000L;
        firstMinute = Math.min(firstMinute, min);
        lastMinute = Math.max(lastMinute, min);
        for (Market.Product p : m.products.values()) {
            Series s = series.computeIfAbsent(p.id(), k -> new Series());
            int i = s.slot(min);
            double b = p.topBid(), a = p.topAsk();
            if (s.lastBid > 0 && b > s.lastBid + 1e-9) s.bidUp[i]++;
            if (s.lastAsk > 0 && a > 0 && a < s.lastAsk - 1e-9) s.askDown[i]++;
            if (b > 0) { s.bid[i] = (float) b; s.lastBid = b; }
            if (a > 0) { s.ask[i] = (float) a; s.lastAsk = a; }
        }
    }

    /** Minutes of history we have (capped at the window). */
    public synchronized int coveredMinutes() {
        if (lastMinute == 0) return 0;
        return (int) Math.min(MINUTES, lastMinute - firstMinute + 1);
    }

    public record Stats(int minutes, double bidUndercutsPerHour, double askUndercutsPerHour,
                        double medianBid, double medianAsk, double volatilityPerSqrtHour) {}

    /** Stats over the last {@code window} minutes, or null when there's nothing for this product. */
    public synchronized Stats stats(String id, int window) {
        Series s = series.get(id);
        if (s == null || lastMinute == 0) return null;
        window = Math.min(window, MINUTES);
        long from = lastMinute - window + 1;
        int n = 0, up = 0, down = 0;
        float[] bids = new float[window], asks = new float[window];
        int nb = 0, na = 0;
        double sumSq = 0; int returns = 0; double prevMid = 0;
        for (long m = from; m <= lastMinute; m++) {
            int i = (int) Math.floorMod(m, (long) MINUTES);
            if (s.minute[i] != m) { prevMid = 0; continue; }
            n++;
            up += s.bidUp[i];
            down += s.askDown[i];
            if (s.bid[i] > 0) bids[nb++] = s.bid[i];
            if (s.ask[i] > 0) asks[na++] = s.ask[i];
            if (s.bid[i] > 0 && s.ask[i] > 0) {
                double mid = (s.bid[i] + s.ask[i]) / 2.0;
                if (prevMid > 0) { double r = Math.log(mid / prevMid); sumSq += r * r; returns++; }
                prevMid = mid;
            } else prevMid = 0;
        }
        if (n == 0) return null;
        double hours = n / 60.0;
        double vol = returns > 5 ? Math.sqrt(sumSq / returns) * Math.sqrt(60) : Double.NaN;
        return new Stats(n, up / hours, down / hours, median(bids, nb), median(asks, na), vol);
    }

    /**
     * How far both prices are from where they were 30 to 120 minutes ago, as {buy, sell} (-0.1 = 10% lower), or null
     * without half an hour of that history.
     */
    public synchronized double[] trend(String id, double bidNow, double askNow) {
        Series s = series.get(id);
        if (s == null || lastMinute == 0 || bidNow <= 0 || askNow <= 0) return null;
        float[] bids = new float[90], asks = new float[90];
        int n = 0;
        for (long m = lastMinute - 119; m <= lastMinute - 30; m++) {
            int i = (int) Math.floorMod(m, (long) MINUTES);
            if (s.minute[i] != m || s.bid[i] <= 0 || s.ask[i] <= 0) continue;
            bids[n] = s.bid[i];
            asks[n++] = s.ask[i];
        }
        return n < 30 ? null : new double[]{bidNow / median(bids, n) - 1, askNow / median(asks, n) - 1};
    }

    private static double median(float[] v, int n) {
        if (n == 0) return Double.NaN;
        float[] c = Arrays.copyOf(v, n);
        Arrays.sort(c);
        return n % 2 == 1 ? c[n / 2] : (c[n / 2 - 1] + c[n / 2]) / 2.0;
    }

    // ------------------------------------------------------------------ saving

    public synchronized void save(OutputStream raw) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeInt(VERSION);
            out.writeLong(firstMinute);
            out.writeLong(lastMinute);
            out.writeInt(series.size());
            for (Map.Entry<String, Series> e : series.entrySet()) {
                Series s = e.getValue();
                out.writeUTF(e.getKey());
                out.writeDouble(s.lastBid);
                out.writeDouble(s.lastAsk);
                for (int i = 0; i < MINUTES; i++) {
                    out.writeLong(s.minute[i]);
                    out.writeFloat(s.bid[i]);
                    out.writeFloat(s.ask[i]);
                    out.writeShort(s.bidUp[i]);
                    out.writeShort(s.askDown[i]);
                }
            }
        }
    }

    public synchronized void load(InputStream raw) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            if (in.readInt() != VERSION) return;
            firstMinute = in.readLong();
            lastMinute = in.readLong();
            int count = in.readInt();
            series.clear();
            for (int k = 0; k < count; k++) {
                Series s = new Series();
                String id = in.readUTF();
                s.lastBid = in.readDouble();
                s.lastAsk = in.readDouble();
                for (int i = 0; i < MINUTES; i++) {
                    s.minute[i] = in.readLong();
                    s.bid[i] = in.readFloat();
                    s.ask[i] = in.readFloat();
                    s.bidUp[i] = in.readShort();
                    s.askDown[i] = in.readShort();
                }
                series.put(id, s);
            }
            // a gap since the last session: the stored "last" prices are stale, don't count the jump as an undercut
            for (Series s : series.values()) { s.lastBid = 0; s.lastAsk = 0; }
        }
    }
}
