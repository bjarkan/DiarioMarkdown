package com.buddyapps.diario;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Application-scoped background sync engine:
 * - Saves entries locally immediately and uploads them asynchronously on a dedicated queue.
 * - Downloads entire months in the background (up to 4 parallel fetches) into LocalDiaryCache
 *   so switching between days is instantaneous.
 */
public class SyncManager {

    public interface Listener {
        void onMonthDaysUpdated(int year, int month, Set<Integer> days);
        void onDaySyncedFromRemote(int year, int month, int day, String content);
        void onMonthSyncStateChanged(int year, int month, boolean syncing, String statusMessage, boolean isError);
        void onUploadStateChanged(int pendingCount, String statusMessage, boolean isError);
    }

    private static volatile SyncManager instance;

    private final Context appContext;
    private final LocalDiaryCache cache;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService uploadExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService monthCoordinatorExecutor = Executors.newCachedThreadPool();
    private final ExecutorService downloadPool = Executors.newFixedThreadPool(4);
    private final AtomicInteger monthSyncToken = new AtomicInteger(0);

    private volatile Listener listener;

    private SyncManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.cache = new LocalDiaryCache(this.appContext);
    }

    public static SyncManager getInstance(Context context) {
        if (instance == null) {
            synchronized (SyncManager.class) {
                if (instance == null) {
                    instance = new SyncManager(context);
                }
            }
        }
        return instance;
    }

    public LocalDiaryCache getCache() {
        return cache;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /**
     * Saves the Markdown entry to local storage immediately and queues an asynchronous remote upload.
     */
    public void saveLocalAndQueueUpload(SettingsRepository settings,
                                        int year, int month, int day, String content) throws Exception {
        String provider = settings.getProvider();
        String baseFolder = settings.getBaseFolder();

        cache.writeEntry(provider, baseFolder, year, month, day, content);
        cache.markPendingUpload(provider, baseFolder, year, month, day);

        int pending = cache.countPendingUploads(provider, baseFolder);
        notifyUploadState(pending, "Guardado local · Subiendo en segundo plano...", false);

        triggerPendingUploads(settings);
    }

    /**
     * Triggers background upload of all pending entries for the current storage backend.
     */
    public void triggerPendingUploads(SettingsRepository settings) {
        if (!settings.isConfigured()) return;
        final String provider = settings.getProvider();
        final String baseFolder = settings.getBaseFolder();
        final DiaryStorage storage = settings.createStorage();

        uploadExecutor.execute(() -> {
            List<LocalDiaryCache.PendingItem> queue = cache.getPendingUploads(provider, baseFolder);
            if (queue.isEmpty()) return;

            int uploaded = 0;
            String lastError = null;
            for (LocalDiaryCache.PendingItem item : queue) {
                try {
                    String localText = cache.readEntry(
                            item.provider, item.baseFolder, item.year, item.month, item.day);
                    storage.saveEntry(item.year, item.month, item.day, localText);
                    cache.clearPendingIfRevisionMatches(item.key, item.revision);
                    uploaded++;
                } catch (Exception e) {
                    lastError = e.getMessage() != null ? e.getMessage() : e.toString();
                }
            }

            int remaining = cache.countPendingUploads(provider, baseFolder);
            if (remaining == 0 && uploaded > 0) {
                notifyUploadState(0, "Sincronizado en la nube ✓", false);
            } else if (lastError != null) {
                notifyUploadState(remaining,
                        "Guardado local (" + remaining + " pendiente" + (remaining == 1 ? "" : "s")
                                + "): " + lastError, true);
            }
        });
    }

    /**
     * Downloads the entire month's Markdown entries in the background into LocalDiaryCache.
     * Never overwrites entries that have pending local uploads.
     */
    public void syncMonthInBackground(SettingsRepository settings, int year, int month, int priorityDay) {
        if (!settings.isConfigured()) {
            notifyMonthSyncState(year, month, false, "Configura WebDAV o Google Drive en Ajustes", false);
            return;
        }

        // First make sure any pending uploads are flushed in background
        triggerPendingUploads(settings);

        final int token = monthSyncToken.incrementAndGet();
        final String provider = settings.getProvider();
        final String baseFolder = settings.getBaseFolder();
        final DiaryStorage storage = settings.createStorage();

        notifyMonthSyncState(year, month, true, "Sincronizando mes...", false);

        monthCoordinatorExecutor.execute(() -> {
            try {
                Set<Integer> remoteDays = storage.listDaysWithEntries(year, month);
                if (token != monthSyncToken.get()) return;

                // Union remote days with any locally pending days so unsynced notes stay highlighted green
                Set<Integer> localDays = cache.listLocalDays(provider, baseFolder, year, month);
                Set<Integer> mergedDays = new HashSet<>(remoteDays);
                for (Integer localDay : localDays) {
                    if (cache.isPendingUpload(provider, baseFolder, year, month, localDay)) {
                        mergedDays.add(localDay);
                    } else if (!remoteDays.contains(localDay)) {
                        // File was removed remotely and is not pending locally -> remove stale cache
                        cache.deleteLocalEntry(provider, baseFolder, year, month, localDay);
                    }
                }
                notifyMonthDays(year, month, mergedDays);

                // Build ordered download list, prioritizing the currently selected day first
                List<Integer> toDownload = new ArrayList<>();
                if (remoteDays.contains(priorityDay)
                        && !cache.isPendingUpload(provider, baseFolder, year, month, priorityDay)) {
                    toDownload.add(priorityDay);
                }
                List<Integer> sorted = new ArrayList<>(remoteDays);
                Collections.sort(sorted);
                for (Integer d : sorted) {
                    if (d == priorityDay) continue;
                    if (!cache.isPendingUpload(provider, baseFolder, year, month, d)) {
                        toDownload.add(d);
                    }
                }

                if (toDownload.isEmpty()) {
                    int pending = cache.countPendingUploads(provider, baseFolder);
                    String doneMsg = pending > 0
                            ? "Mes sincronizado (" + pending + " pendiente" + (pending == 1 ? "" : "s") + ")"
                            : "Mes sincronizado";
                    notifyMonthSyncState(year, month, false, doneMsg, false);
                    return;
                }

                final int total = toDownload.size();
                final AtomicInteger completed = new AtomicInteger(0);
                final AtomicInteger errors = new AtomicInteger(0);
                final CountDownLatch latch = new CountDownLatch(total);

                for (final int day : toDownload) {
                    downloadPool.execute(() -> {
                        try {
                            if (token != monthSyncToken.get()) return;
                            if (cache.isPendingUpload(provider, baseFolder, year, month, day)) return;

                            String remoteContent = storage.loadEntry(year, month, day);
                            // Re-check pending flag right before writing so we never clobber a concurrent save
                            if (!cache.isPendingUpload(provider, baseFolder, year, month, day)) {
                                String oldLocal = cache.readEntry(provider, baseFolder, year, month, day);
                                boolean hadLocal = cache.hasLocalEntry(provider, baseFolder, year, month, day);
                                cache.writeEntry(provider, baseFolder, year, month, day, remoteContent);
                                if (!hadLocal || !oldLocal.equals(remoteContent)) {
                                    notifyDaySynced(year, month, day, remoteContent);
                                }
                            }
                        } catch (Exception e) {
                            errors.incrementAndGet();
                        } finally {
                            int done = completed.incrementAndGet();
                            if (token == monthSyncToken.get() && done < total) {
                                notifyMonthSyncState(year, month, true,
                                        "Descargando mes (" + done + "/" + total + ")...", false);
                            }
                            latch.countDown();
                        }
                    });
                }

                latch.await();
                if (token != monthSyncToken.get()) return;

                int pending = cache.countPendingUploads(provider, baseFolder);
                if (errors.get() > 0) {
                    notifyMonthSyncState(year, month, false,
                            "Mes sincronizado parcialmente (" + errors.get() + " error"
                                    + (errors.get() == 1 ? "" : "es") + ")", true);
                } else if (pending > 0) {
                    notifyMonthSyncState(year, month, false,
                            "Mes descargado (" + pending + " subida" + (pending == 1 ? "" : "s") + " pendiente"
                                    + (pending == 1 ? "" : "s") + ")", false);
                } else {
                    notifyMonthSyncState(year, month, false, "Mes sincronizado ✓", false);
                }
            } catch (Exception e) {
                if (token != monthSyncToken.get()) return;
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                notifyMonthSyncState(year, month, false, "Modo local (sin sync): " + err, true);
            }
        });
    }

    private void notifyMonthDays(int year, int month, Set<Integer> days) {
        mainHandler.post(() -> {
            Listener l = listener;
            if (l != null) l.onMonthDaysUpdated(year, month, days);
        });
    }

    private void notifyDaySynced(int year, int month, int day, String content) {
        mainHandler.post(() -> {
            Listener l = listener;
            if (l != null) l.onDaySyncedFromRemote(year, month, day, content);
        });
    }

    private void notifyMonthSyncState(int year, int month, boolean syncing, String msg, boolean isError) {
        mainHandler.post(() -> {
            Listener l = listener;
            if (l != null) l.onMonthSyncStateChanged(year, month, syncing, msg, isError);
        });
    }

    private void notifyUploadState(int pendingCount, String msg, boolean isError) {
        mainHandler.post(() -> {
            Listener l = listener;
            if (l != null) l.onUploadStateChanged(pendingCount, msg, isError);
        });
    }
}
