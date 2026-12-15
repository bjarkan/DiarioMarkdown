package com.buddyapps.diario;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity implements SyncManager.Listener {

    private static final int REQ_SETTINGS = 1001;

    private static final String STATE_SEL_YEAR = "sel_year";
    private static final String STATE_SEL_MONTH = "sel_month";
    private static final String STATE_SEL_DAY = "sel_day";
    private static final String STATE_DISP_YEAR = "disp_year";
    private static final String STATE_DISP_MONTH = "disp_month";
    private static final String STATE_ORIGINAL_CONTENT = "orig_content";
    private static final String STATE_CURRENT_CONTENT = "curr_content";
    private static final String STATE_DAYS_WITH_ENTRIES = "days_entries";

    private SettingsRepository settings;
    private SyncManager syncManager;

    // Views
    private View rootContainer;
    private View calendarCard;
    private Button btnShowCalendar;
    private TextView tvProviderBadge;
    private TextView tvMonthTitle;
    private ProgressBar pbMonthLoading;
    private GridLayout calendarGrid;
    private TextView tvFilePath;
    private TextView tvUnsavedBadge;
    private ProgressBar pbEntryLoading;
    private EditText etEditor;
    private TextView tvStatusMessage;
    private Button btnDiscard;
    private Button btnSave;

    // Date & editor state
    private int todayYear, todayMonth, todayDay;
    private int selectedYear, selectedMonth, selectedDay;
    private int displayedYear, displayedMonth;
    private final Set<Integer> daysWithEntries = new HashSet<>();

    private String originalContent = "";
    private boolean isDirty = false;
    private boolean suppressTextWatcher = false;
    private boolean isCalendarStackedOnTop = true;
    private boolean calendarHiddenForTyping = false;
    private boolean imeWasVisible = false;

    private OnBackInvokedCallback backInvokedCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        settings = new SettingsRepository(this);
        syncManager = SyncManager.getInstance(this);
        initToday();
        bindViews();
        applySystemInsets();
        setupListeners();
        setupBackNavigation();

        if (savedInstanceState != null) {
            selectedYear = savedInstanceState.getInt(STATE_SEL_YEAR, todayYear);
            selectedMonth = savedInstanceState.getInt(STATE_SEL_MONTH, todayMonth);
            selectedDay = savedInstanceState.getInt(STATE_SEL_DAY, todayDay);
            displayedYear = savedInstanceState.getInt(STATE_DISP_YEAR, selectedYear);
            displayedMonth = savedInstanceState.getInt(STATE_DISP_MONTH, selectedMonth);
            originalContent = savedInstanceState.getString(STATE_ORIGINAL_CONTENT, "");
            String restoredCurrent = savedInstanceState.getString(STATE_CURRENT_CONTENT, originalContent);
            ArrayList<Integer> savedDays = savedInstanceState.getIntegerArrayList(STATE_DAYS_WITH_ENTRIES);
            daysWithEntries.clear();
            if (savedDays != null) daysWithEntries.addAll(savedDays);

            updateProviderBadge();
            updateFilePathHeader();
            renderCalendar();
            setEditorTextProgrammatically(restoredCurrent);
            recalculateDirtyState();
        } else {
            selectedYear = todayYear;
            selectedMonth = todayMonth;
            selectedDay = todayDay;
            displayedYear = todayYear;
            displayedMonth = todayMonth;

            updateProviderBadge();
            updateFilePathHeader();
            loadLocalMonthIntoCalendar();
            loadSelectedEntryFromLocal();
            triggerBackgroundMonthSync();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        syncManager.setListener(this);
        updateProviderBadge();
        syncManager.triggerPendingUploads(settings);
    }

    @Override
    protected void onStop() {
        super.onStop();
        syncManager.setListener(null);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SEL_YEAR, selectedYear);
        outState.putInt(STATE_SEL_MONTH, selectedMonth);
        outState.putInt(STATE_SEL_DAY, selectedDay);
        outState.putInt(STATE_DISP_YEAR, displayedYear);
        outState.putInt(STATE_DISP_MONTH, displayedMonth);
        outState.putString(STATE_ORIGINAL_CONTENT, originalContent);
        outState.putString(STATE_CURRENT_CONTENT, etEditor.getText().toString());
        outState.putIntegerArrayList(STATE_DAYS_WITH_ENTRIES, new ArrayList<>(daysWithEntries));
    }

    private void initToday() {
        Calendar now = Calendar.getInstance();
        todayYear = now.get(Calendar.YEAR);
        todayMonth = now.get(Calendar.MONTH) + 1;
        todayDay = now.get(Calendar.DAY_OF_MONTH);
    }

    private void applySystemInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            View topBar = findViewById(R.id.topBar);
            final int origTop = topBar.getPaddingTop();
            rootContainer.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                topBar.setPadding(topBar.getPaddingLeft(), origTop + bars.top,
                        topBar.getPaddingRight(), topBar.getPaddingBottom());
                v.setPadding(bars.left, 0, bars.right, Math.max(bars.bottom, ime.bottom));

                if (isCalendarStackedOnTop) {
                    boolean imeVisible = insets.isVisible(WindowInsets.Type.ime()) || ime.bottom > 0;
                    if (imeVisible) {
                        imeWasVisible = true;
                        setCalendarHiddenForTyping(true);
                    } else if (imeWasVisible) {
                        imeWasVisible = false;
                        setCalendarHiddenForTyping(false);
                        etEditor.clearFocus();
                        rootContainer.requestFocus();
                    }
                }
                return WindowInsets.CONSUMED;
            });
        }
    }

    private void bindViews() {
        rootContainer = findViewById(R.id.rootContainer);
        calendarCard = findViewById(R.id.calendarCard);
        btnShowCalendar = findViewById(R.id.btnShowCalendar);
        isCalendarStackedOnTop = (findViewById(R.id.calendarSidePane) == null);

        tvProviderBadge = findViewById(R.id.tvProviderBadge);
        tvMonthTitle = findViewById(R.id.tvMonthTitle);
        pbMonthLoading = findViewById(R.id.pbMonthLoading);
        calendarGrid = findViewById(R.id.calendarGrid);
        tvFilePath = findViewById(R.id.tvFilePath);
        tvUnsavedBadge = findViewById(R.id.tvUnsavedBadge);
        pbEntryLoading = findViewById(R.id.pbEntryLoading);
        etEditor = findViewById(R.id.etEditor);
        tvStatusMessage = findViewById(R.id.tvStatusMessage);
        btnDiscard = findViewById(R.id.btnDiscard);
        btnSave = findViewById(R.id.btnSave);

        rootContainer.requestFocus();
    }

    private void setupListeners() {
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                guardUnsavedChanges(() -> {
                    Intent i = new Intent(MainActivity.this, SettingsActivity.class);
                    startActivityForResult(i, REQ_SETTINGS);
                }));

        findViewById(R.id.btnRefresh).setOnClickListener(v ->
                guardUnsavedChanges(() -> {
                    loadLocalMonthIntoCalendar();
                    loadSelectedEntryFromLocal();
                    triggerBackgroundMonthSync();
                }));

        findViewById(R.id.btnPrevMonth).setOnClickListener(v ->
                guardUnsavedChanges(() -> shiftMonth(-1)));

        findViewById(R.id.btnNextMonth).setOnClickListener(v ->
                guardUnsavedChanges(() -> shiftMonth(1)));

        findViewById(R.id.btnToday).setOnClickListener(v ->
                guardUnsavedChanges(this::goToToday));

        // Markdown formatting toolbar (12 buttons)
        findViewById(R.id.btnMdBold).setOnClickListener(v ->
                MarkdownToolbarHelper.wrapInline(etEditor, "**", "**", "texto"));
        findViewById(R.id.btnMdItalic).setOnClickListener(v ->
                MarkdownToolbarHelper.wrapInline(etEditor, "*", "*", "texto"));
        findViewById(R.id.btnMdStrike).setOnClickListener(v ->
                MarkdownToolbarHelper.wrapInline(etEditor, "~~", "~~", "texto"));
        findViewById(R.id.btnMdH1).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "# "));
        findViewById(R.id.btnMdH2).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "## "));
        findViewById(R.id.btnMdH3).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "### "));
        findViewById(R.id.btnMdBullet).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "- "));
        findViewById(R.id.btnMdNumbered).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "1. "));
        findViewById(R.id.btnMdTask).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "- [ ] "));
        findViewById(R.id.btnMdQuote).setOnClickListener(v ->
                MarkdownToolbarHelper.applyLinePrefix(etEditor, "> "));
        findViewById(R.id.btnMdCode).setOnClickListener(v ->
                MarkdownToolbarHelper.wrapInline(etEditor, "`", "`", "código"));
        findViewById(R.id.btnMdLink).setOnClickListener(v ->
                MarkdownToolbarHelper.insertLink(etEditor));

        // Strict manual save & discard
        btnDiscard.setOnClickListener(v -> confirmDiscardCurrent());
        btnSave.setOnClickListener(v -> saveCurrentEntry());
        btnShowCalendar.setOnClickListener(v -> showCalendarAndHideKeyboard());

        etEditor.setOnFocusChangeListener((v, hasFocus) -> {
            if (isCalendarStackedOnTop && hasFocus) {
                setCalendarHiddenForTyping(true);
            }
        });
        etEditor.setOnClickListener(v -> {
            if (isCalendarStackedOnTop) {
                setCalendarHiddenForTyping(true);
            }
        });

        etEditor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (!suppressTextWatcher) {
                    recalculateDirtyState();
                }
            }
        });
    }

    private void setupBackNavigation() {
        if (Build.VERSION.SDK_INT >= 33) {
            backInvokedCallback = this::handleBackAction;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backInvokedCallback);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBackAction();
    }

    private void handleBackAction() {
        if (isCalendarStackedOnTop && calendarHiddenForTyping) {
            showCalendarAndHideKeyboard();
            return;
        }
        if (isDirty) {
            showUnsavedChangesDialog(this::finish);
        } else {
            finish();
        }
    }

    private void setCalendarHiddenForTyping(boolean hide) {
        if (!isCalendarStackedOnTop) {
            calendarHiddenForTyping = false;
            calendarCard.setVisibility(View.VISIBLE);
            btnShowCalendar.setVisibility(View.GONE);
            return;
        }
        if (calendarHiddenForTyping == hide) return;
        calendarHiddenForTyping = hide;
        calendarCard.setVisibility(hide ? View.GONE : View.VISIBLE);
        btnShowCalendar.setVisibility(hide ? View.VISIBLE : View.GONE);
    }

    private void showCalendarAndHideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(etEditor.getWindowToken(), 0);
        }
        etEditor.clearFocus();
        rootContainer.requestFocus();
        imeWasVisible = false;
        setCalendarHiddenForTyping(false);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SETTINGS && resultCode == RESULT_OK) {
            updateProviderBadge();
            updateFilePathHeader();
            loadLocalMonthIntoCalendar();
            loadSelectedEntryFromLocal();
            triggerBackgroundMonthSync();
        }
    }

    private void updateProviderBadge() {
        String provider = settings.getProvider();
        String folder = settings.getBaseFolder();
        int pending = syncManager.getCache().countPendingUploads(provider, folder);
        String pendingText = pending > 0 ? " · " + pending + " pendiente" + (pending == 1 ? "" : "s") : "";

        if (!settings.isConfigured()) {
            tvProviderBadge.setText("Modo local · Pulsa Ajustes para sincronizar");
        } else if (SettingsRepository.PROVIDER_GDRIVE.equals(provider)) {
            String email = settings.getDriveAccountEmail();
            String suffix = email.isEmpty() ? "" : " · " + email;
            tvProviderBadge.setText("Google Drive (/" + folder + ")" + suffix + pendingText);
        } else {
            tvProviderBadge.setText("WebDAV (/" + folder + ")" + pendingText);
        }
    }

    private void updateFilePathHeader() {
        String path = DatePathHelper.fullFilePath(
                settings.getBaseFolder(), selectedYear, selectedMonth, selectedDay);
        tvFilePath.setText(path);
    }

    private void recalculateDirtyState() {
        String current = etEditor.getText() == null ? "" : etEditor.getText().toString();
        isDirty = !current.equals(originalContent);
        tvUnsavedBadge.setVisibility(isDirty ? View.VISIBLE : View.GONE);
        btnSave.setEnabled(isDirty);
        btnDiscard.setEnabled(isDirty);
    }

    private void setEditorTextProgrammatically(String text) {
        suppressTextWatcher = true;
        etEditor.setText(text == null ? "" : text);
        suppressTextWatcher = false;
    }

    private void shiftMonth(int delta) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.DAY_OF_MONTH, 1);
        cal.set(Calendar.YEAR, displayedYear);
        cal.set(Calendar.MONTH, displayedMonth - 1);
        cal.add(Calendar.MONTH, delta);
        displayedYear = cal.get(Calendar.YEAR);
        displayedMonth = cal.get(Calendar.MONTH) + 1;

        loadLocalMonthIntoCalendar();
        triggerBackgroundMonthSync();
    }

    private void goToToday() {
        initToday();
        boolean monthChanged = (displayedYear != todayYear || displayedMonth != todayMonth);
        displayedYear = todayYear;
        displayedMonth = todayMonth;
        selectedYear = todayYear;
        selectedMonth = todayMonth;
        selectedDay = todayDay;

        updateFilePathHeader();
        if (monthChanged) {
            loadLocalMonthIntoCalendar();
            loadSelectedEntryFromLocal();
            triggerBackgroundMonthSync();
        } else {
            renderCalendar();
            loadSelectedEntryFromLocal();
        }
    }

    private void selectDay(int day) {
        selectedYear = displayedYear;
        selectedMonth = displayedMonth;
        selectedDay = day;
        updateFilePathHeader();
        renderCalendar();
        loadSelectedEntryFromLocal();
    }

    /** Instant local read of cached days for the displayed month. */
    private void loadLocalMonthIntoCalendar() {
        Set<Integer> localDays = syncManager.getCache().listLocalDays(
                settings.getProvider(), settings.getBaseFolder(), displayedYear, displayedMonth);
        daysWithEntries.clear();
        daysWithEntries.addAll(localDays);
        renderCalendar();
    }

    /** Instant local read of the selected day's Markdown file (< 1 ms, zero UI lock). */
    private void loadSelectedEntryFromLocal() {
        String provider = settings.getProvider();
        String baseFolder = settings.getBaseFolder();
        LocalDiaryCache cache = syncManager.getCache();

        boolean exists = cache.hasLocalEntry(provider, baseFolder, selectedYear, selectedMonth, selectedDay);
        String content = exists
                ? cache.readEntry(provider, baseFolder, selectedYear, selectedMonth, selectedDay)
                : "";
        boolean pending = cache.isPendingUpload(provider, baseFolder, selectedYear, selectedMonth, selectedDay);

        originalContent = content;
        setEditorTextProgrammatically(originalContent);
        recalculateDirtyState();

        if (pending) {
            setStatus("Guardado local (pendiente de subir)", false);
        } else if (exists && !content.isEmpty()) {
            setStatus("Cargado desde caché local", false);
        } else {
            setStatus("Día sin anotación", false);
        }
    }

    private void triggerBackgroundMonthSync() {
        int priorityDay = (displayedYear == selectedYear && displayedMonth == selectedMonth)
                ? selectedDay : -1;
        syncManager.syncMonthInBackground(settings, displayedYear, displayedMonth, priorityDay);
    }

    private void renderCalendar() {
        tvMonthTitle.setText(DatePathHelper.monthDisplayName(displayedMonth) + " " + displayedYear);
        calendarGrid.removeAllViews();

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, displayedYear);
        cal.set(Calendar.MONTH, displayedMonth - 1);
        cal.set(Calendar.DAY_OF_MONTH, 1);

        int daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        // Monday = 0 .. Sunday = 6
        int firstCol = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7;

        int cellHeightPx = dpToPx(34);
        int cellMarginPx = dpToPx(2);

        int totalCells = firstCol + daysInMonth;
        int rows = (int) Math.ceil(totalCells / 7.0);
        calendarGrid.setRowCount(rows);

        for (int i = 0; i < totalCells; i++) {
            int row = i / 7;
            int col = i % 7;

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(row),
                    GridLayout.spec(col, 1f));
            lp.width = 0;
            lp.height = cellHeightPx;
            lp.setMargins(cellMarginPx, cellMarginPx, cellMarginPx, cellMarginPx);

            if (i < firstCol) {
                View empty = new View(this);
                empty.setLayoutParams(lp);
                calendarGrid.addView(empty);
                continue;
            }

            final int dayNum = i - firstCol + 1;
            TextView tv = new TextView(this);
            tv.setLayoutParams(lp);
            tv.setGravity(Gravity.CENTER);
            tv.setText(String.valueOf(dayNum));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);

            boolean isSelected = (displayedYear == selectedYear
                    && displayedMonth == selectedMonth
                    && dayNum == selectedDay);
            boolean hasEntry = daysWithEntries.contains(dayNum);
            boolean isToday = (displayedYear == todayYear
                    && displayedMonth == todayMonth
                    && dayNum == todayDay);

            if (isSelected && hasEntry) {
                tv.setBackgroundResource(R.drawable.bg_day_selected_entry);
                tv.setTextColor(Color.WHITE);
                tv.setTypeface(null, Typeface.BOLD);
            } else if (isSelected) {
                tv.setBackgroundResource(R.drawable.bg_day_selected);
                tv.setTextColor(Color.WHITE);
                tv.setTypeface(null, Typeface.BOLD);
            } else if (hasEntry) {
                tv.setBackgroundResource(R.drawable.bg_day_entry);
                tv.setTextColor(Color.WHITE);
                tv.setTypeface(null, Typeface.BOLD);
            } else if (isToday) {
                tv.setBackgroundResource(R.drawable.bg_day_today);
                tv.setTextColor(Color.parseColor("#1565C0"));
                tv.setTypeface(null, Typeface.BOLD);
            } else {
                tv.setBackgroundResource(R.drawable.bg_day_normal);
                tv.setTextColor(Color.parseColor("#1E293B"));
                tv.setTypeface(null, Typeface.NORMAL);
            }

            tv.setOnClickListener(v -> {
                if (displayedYear == selectedYear && displayedMonth == selectedMonth && dayNum == selectedDay) {
                    return;
                }
                guardUnsavedChanges(() -> selectDay(dayNum));
            });

            calendarGrid.addView(tv);
        }
    }

    /**
     * Strict manual save: writes Markdown file locally right away and queues background remote upload.
     */
    private void saveCurrentEntry() {
        final String textToSave = etEditor.getText().toString();
        try {
            syncManager.saveLocalAndQueueUpload(
                    settings, selectedYear, selectedMonth, selectedDay, textToSave);

            originalContent = textToSave;
            recalculateDirtyState();

            if (displayedYear == selectedYear && displayedMonth == selectedMonth) {
                daysWithEntries.add(selectedDay);
                renderCalendar();
            }
            updateProviderBadge();

            if (settings.isConfigured()) {
                pbEntryLoading.setVisibility(View.VISIBLE);
                setStatus("Guardado local · Subiendo...", false);
                Toast.makeText(this, "Guardado (subiendo en segundo plano)", Toast.LENGTH_SHORT).show();
            } else {
                setStatus("Guardado localmente · Configura WebDAV/Drive en Ajustes", false);
                Toast.makeText(this, "Guardado localmente", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            String err = e.getMessage() != null ? e.getMessage() : e.toString();
            setStatus("Error guardando en disco local: " + err, true);
            Toast.makeText(this, "Error al guardar: " + err, Toast.LENGTH_LONG).show();
        }
    }

    // ---- SyncManager.Listener callbacks (always delivered on main thread) ----

    @Override
    public void onMonthDaysUpdated(int year, int month, Set<Integer> days) {
        if (year != displayedYear || month != displayedMonth) return;
        daysWithEntries.clear();
        daysWithEntries.addAll(days);
        renderCalendar();
    }

    @Override
    public void onDaySyncedFromRemote(int year, int month, int day, String content) {
        if (year == selectedYear && month == selectedMonth && day == selectedDay) {
            if (!isDirty) {
                originalContent = content == null ? "" : content;
                setEditorTextProgrammatically(originalContent);
                recalculateDirtyState();
            }
        }
    }

    @Override
    public void onMonthSyncStateChanged(int year, int month, boolean syncing,
                                        String statusMessage, boolean isError) {
        if (year != displayedYear || month != displayedMonth) return;
        pbMonthLoading.setVisibility(syncing ? View.VISIBLE : View.GONE);
        if (statusMessage != null && !statusMessage.isEmpty()) {
            setStatus(statusMessage, isError);
        }
        updateProviderBadge();
    }

    @Override
    public void onUploadStateChanged(int pendingCount, String statusMessage, boolean isError) {
        pbEntryLoading.setVisibility(pendingCount > 0 && !isError ? View.VISIBLE : View.GONE);
        updateProviderBadge();
        if (statusMessage != null && !statusMessage.isEmpty()) {
            setStatus(statusMessage, isError);
        }
    }

    // ---- Unsaved changes protection ----

    private void confirmDiscardCurrent() {
        if (!isDirty) return;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.discard_dialog_title)
                .setMessage(R.string.discard_dialog_message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_discard, (d, w) -> {
                    setEditorTextProgrammatically(originalContent);
                    recalculateDirtyState();
                    setStatus("Cambios descartados", false);
                })
                .create();
        dialog.show();
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setTextColor(Color.parseColor("#C62828"));
            positive.setTypeface(null, Typeface.BOLD);
        }
    }

    private void guardUnsavedChanges(Runnable onProceed) {
        if (!isDirty) {
            onProceed.run();
            return;
        }
        showUnsavedChangesDialog(() -> {
            setEditorTextProgrammatically(originalContent);
            recalculateDirtyState();
            onProceed.run();
        });
    }

    private void showUnsavedChangesDialog(Runnable onDiscardAndContinue) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.unsaved_dialog_title)
                .setMessage(R.string.unsaved_dialog_message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_discard_changes, (d, w) -> onDiscardAndContinue.run())
                .create();
        dialog.show();
        Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setTextColor(Color.parseColor("#C62828"));
            positive.setTypeface(null, Typeface.BOLD);
        }
    }

    private void setStatus(String msg, boolean isError) {
        tvStatusMessage.setText(msg);
        tvStatusMessage.setTextColor(Color.parseColor(isError ? "#C62828" : "#546E7A"));
    }

    private int dpToPx(int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            try {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback);
            } catch (Exception ignored) {}
        }
    }
}
