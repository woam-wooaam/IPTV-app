package fr.moniptv.core;

import java.util.ArrayList;
import java.util.List;

/** Films and episodes waiting for their turn. Usable from any thread. */
public final class DownloadQueue<T extends DownloadQueue.Item> {
    public interface Item {
        String id();
        String url();
        long order();
        void order(long n);
    }

    private final List<T> items = new ArrayList<>();
    /** Paused by the user, or because the drive is full. */
    private boolean held;

    public synchronized boolean held() { return held; }
    public synchronized void hold(boolean on) { held = on; }
    public synchronized int size() { return items.size(); }
    public synchronized List<T> list() { return new ArrayList<>(items); }

    /** 1 for the next one, 0 when it is not here. */
    public synchronized int position(String id) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).id().equals(id)) return i + 1;
        return 0;
    }

    public synchronized T byUrl(String url) {
        for (T t : items) if (t.url().equals(url)) return t;
        return null;
    }

    /** Gives it a number at one end, kept on the drive to find the same order after a restart. Does not add it. */
    public synchronized void number(T t, boolean first, long now) {
        long low = now, high = now;
        for (T o : items) { low = Math.min(low, o.order()); high = Math.max(high, o.order()); }
        t.order(first ? low - 1 : high + 1);
    }

    /** At the place that its number gives. Nothing happens when it is already here. */
    public synchronized boolean add(T t) {
        if (position(t.id()) > 0) return false;
        int at = items.size();
        while (at > 0 && items.get(at - 1).order() > t.order()) at--;
        items.add(at, t);
        return true;
    }

    public synchronized T remove(String id) {
        int p = position(id);
        return p == 0 ? null : items.remove(p - 1);
    }

    /** Takes the next one out when there is room for it, otherwise null. */
    public synchronized T next(int running, int limit) { return held || running >= limit || items.isEmpty() ? null : items.remove(0); }
}
