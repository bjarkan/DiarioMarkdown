package com.buddyapps.diario;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Markdown file mirror stored under filesDir/diary_cache/<provider>/<baseFolder>/<YYYY>/<mes>/<DD>.md
 * plus a persistent queue of pending remote uploads with revision numbers to prevent race conditions.
 */
public class LocalDiaryCache {

    private static final String PENDING_PREFS = "diario_pending_uploads";
    private static final Pattern DAY_MD_PATTERN =
            Pattern.compile("^(\\d{2})\\.md$", Pattern.CASE_INSENSITIVE);

    public static final class PendingItem {
        public final String key;
        public final String provider;
        public final String baseFolder;
        public final int year;
        public final int month;
        public final int day;
        public final long revision;

        public PendingItem(String key, String provider, String baseFolder,
                           int year, int month, int day, long revision) {
            this.key = key;
            this.provider = provider;
            this.baseFolder = baseFolder;
            this.year = year;
            this.month = month;
            this.day = day;
            this.revision = revision;
        }
    }

    private final File cacheRoot;
    private final SharedPreferences pendingPrefs;

    public LocalDiaryCache(Context context) {
        Context app = context.getApplicationContext();
        this.cacheRoot = new File(app.getFilesDir(), "diary_cache");
        this.pendingPrefs = app.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE);
    }

    private File monthDir(String provider, String baseFolder, int year, int month1Based) {
        String safeProvider = (provider == null || provider.isEmpty())
                ? SettingsRepository.PROVIDER_WEBDAV : provider;
        File dir = new File(cacheRoot, safeProvider);
        for (String seg : DatePathHelper.baseFolderSegments(baseFolder)) {
            dir = new File(dir, seg);
        }
        dir = new File(dir, DatePathHelper.yearFolder(year));
        dir = new File(dir, DatePathHelper.monthAbbr(month1Based));
        return dir;
    }

    public File entryFile(String provider, String baseFolder, int year, int month1Based, int day) {
        return new File(monthDir(provider, baseFolder, year, month1Based),
                DatePathHelper.dayFileName(day));
    }

    public static String pendingKey(String provider, String baseFolder, int year, int month1Based, int day) {
        return String.format(Locale.US, "%s|%s|%04d|%02d|%02d",
                provider, DatePathHelper.normalizeBaseFolder(baseFolder), year, month1Based, day);
    }

    public synchronized boolean hasLocalEntry(String provider, String baseFolder, int year, int month1Based, int day) {
        return entryFile(provider, baseFolder, year, month1Based, day).isFile();
    }

    public synchronized String readEntry(String provider, String baseFolder, int year, int month1Based, int day) {
        File f = entryFile(provider, baseFolder, year, month1Based, day);
        if (!f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    public synchronized void writeEntry(String provider, String baseFolder,
                                        int year, int month1Based, int day, String content) throws IOException {
        File f = entryFile(provider, baseFolder, year, month1Based, day);
        File parent = f.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("No se pudo crear la carpeta local " + parent.getAbsolutePath());
        }
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        File tmp = new File(parent, f.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(bytes);
            }
            tmp.delete();
        }
    }

    public synchronized void deleteLocalEntry(String provider, String baseFolder, int year, int month1Based, int day) {
        File f = entryFile(provider, baseFolder, year, month1Based, day);
        if (f.exists()) {
            f.delete();
        }
    }

    public synchronized Set<Integer> listLocalDays(String provider, String baseFolder, int year, int month1Based) {
        Set<Integer> days = new HashSet<>();
        File dir = monthDir(provider, baseFolder, year, month1Based);
        File[] files = dir.listFiles();
        if (files == null) return days;
        for (File f : files) {
            if (!f.isFile()) continue;
            Matcher m = DAY_MD_PATTERN.matcher(f.getName());
            if (m.matches()) {
                int d = Integer.parseInt(m.group(1));
                if (d >= 1 && d <= 31) days.add(d);
            }
        }
        return days;
    }

    /** Marks a date as pending upload and returns its monotonic revision token. */
    public synchronized long markPendingUpload(String provider, String baseFolder,
                                               int year, int month1Based, int day) {
        String key = pendingKey(provider, baseFolder, year, month1Based, day);
        long prev = pendingPrefs.getLong(key, 0L);
        long rev = Math.max(System.currentTimeMillis(), prev + 1L);
        pendingPrefs.edit().putLong(key, rev).commit();
        return rev;
    }

    public synchronized boolean isPendingUpload(String provider, String baseFolder,
                                                int year, int month1Based, int day) {
        String key = pendingKey(provider, baseFolder, year, month1Based, day);
        return pendingPrefs.contains(key);
    }

    /** Clears pending flag only if the file wasn't edited again since expectedRevision. */
    public synchronized boolean clearPendingIfRevisionMatches(String key, long expectedRevision) {
        long current = pendingPrefs.getLong(key, -1L);
        if (current == expectedRevision) {
            pendingPrefs.edit().remove(key).commit();
            return true;
        }
        return false;
    }

    public synchronized List<PendingItem> getPendingUploads(String filterProvider, String filterBaseFolder) {
        List<PendingItem> result = new ArrayList<>();
        String normFolder = filterBaseFolder == null ? null : DatePathHelper.normalizeBaseFolder(filterBaseFolder);
        Map<String, ?> all = pendingPrefs.getAll();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (!(e.getValue() instanceof Long)) continue;
            String key = e.getKey();
            long rev = (Long) e.getValue();
            String[] parts = key.split("\\|");
            if (parts.length != 5) continue;
            String prov = parts[0];
            String folder = parts[1];
            if (filterProvider != null && !filterProvider.equals(prov)) continue;
            if (normFolder != null && !normFolder.equals(folder)) continue;
            try {
                int y = Integer.parseInt(parts[2]);
                int m = Integer.parseInt(parts[3]);
                int d = Integer.parseInt(parts[4]);
                result.add(new PendingItem(key, prov, folder, y, m, d, rev));
            } catch (NumberFormatException ignored) {}
        }
        return result;
    }

    public synchronized int countPendingUploads(String provider, String baseFolder) {
        return getPendingUploads(provider, baseFolder).size();
    }
}
