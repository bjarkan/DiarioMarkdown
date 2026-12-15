package com.buddyapps.diario;

import java.util.Set;

public interface DiaryStorage {

    /**
     * Queries /[BaseFolder]/[YYYY]/[mes_3_letras]/ and returns day numbers (1..31)
     * that have a corresponding DD.md file.
     */
    Set<Integer> listDaysWithEntries(int year, int month1Based) throws Exception;

    /**
     * Loads the markdown content for /[BaseFolder]/[YYYY]/[mes_3_letras]/[DD].md.
     * Returns empty string "" if no entry exists for that date.
     */
    String loadEntry(int year, int month1Based, int day) throws Exception;

    /**
     * Creates missing year/month folders automatically and uploads/updates DD.md.
     */
    void saveEntry(int year, int month1Based, int day, String content) throws Exception;

    /**
     * Verifies connection and credentials, returning a status description in Spanish.
     */
    String testConnection() throws Exception;
}
