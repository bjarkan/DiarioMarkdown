package com.buddyapps.diario;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class DatePathHelper {

    public static final String DEFAULT_BASE_FOLDER = "Diario";

    public static final String[] MONTH_ABBR = {
            "ene", "feb", "mar", "abr", "may", "jun",
            "jul", "ago", "sep", "oct", "nov", "dic"
    };

    public static final String[] MONTH_NAMES = {
            "Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
            "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"
    };

    private DatePathHelper() {}

    public static String normalizeBaseFolder(String raw) {
        if (raw == null) return DEFAULT_BASE_FOLDER;
        String trimmed = raw.trim();
        while (trimmed.startsWith("/")) trimmed = trimmed.substring(1);
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed.isEmpty() ? DEFAULT_BASE_FOLDER : trimmed;
    }

    public static List<String> baseFolderSegments(String raw) {
        String norm = normalizeBaseFolder(raw);
        String[] parts = norm.split("/");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        if (out.isEmpty()) out.add(DEFAULT_BASE_FOLDER);
        return out;
    }

    public static String monthAbbr(int month1Based) {
        int idx = Math.max(0, Math.min(11, month1Based - 1));
        return MONTH_ABBR[idx];
    }

    public static String monthDisplayName(int month1Based) {
        int idx = Math.max(0, Math.min(11, month1Based - 1));
        return MONTH_NAMES[idx];
    }

    public static String yearFolder(int year) {
        return String.format(Locale.US, "%04d", year);
    }

    public static String dayFileName(int day) {
        return String.format(Locale.US, "%02d.md", day);
    }

    /** Returns strict path: /[CarpetaBase]/[YYYY]/[mes_3_letras]/[DD].md */
    public static String fullFilePath(String baseFolder, int year, int month1Based, int day) {
        return "/" + normalizeBaseFolder(baseFolder)
                + "/" + yearFolder(year)
                + "/" + monthAbbr(month1Based)
                + "/" + dayFileName(day);
    }

    /** Returns strict month folder path: /[CarpetaBase]/[YYYY]/[mes_3_letras]/ */
    public static String monthFolderPath(String baseFolder, int year, int month1Based) {
        return "/" + normalizeBaseFolder(baseFolder)
                + "/" + yearFolder(year)
                + "/" + monthAbbr(month1Based) + "/";
    }
}
