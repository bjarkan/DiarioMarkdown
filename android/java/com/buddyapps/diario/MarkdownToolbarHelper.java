package com.buddyapps.diario;

import android.text.Editable;
import android.widget.EditText;

/**
 * Inserts Markdown syntax around the current selection or at the cursor position.
 */
public final class MarkdownToolbarHelper {

    private MarkdownToolbarHelper() {}

    /**
     * Wraps the selected text with prefix and suffix, or inserts prefix + placeholder + suffix
     * and highlights the placeholder so the user can type immediately.
     */
    public static void wrapInline(EditText et, String prefix, String suffix, String placeholder) {
        Editable text = et.getText();
        if (text == null) return;

        int rawStart = Math.max(0, et.getSelectionStart());
        int rawEnd = Math.max(0, et.getSelectionEnd());
        int start = Math.min(rawStart, rawEnd);
        int end = Math.max(rawStart, rawEnd);

        et.requestFocus();
        if (start == end) {
            String insert = prefix + placeholder + suffix;
            text.insert(start, insert);
            et.setSelection(start + prefix.length(), start + prefix.length() + placeholder.length());
        } else {
            CharSequence selected = text.subSequence(start, end);
            text.replace(start, end, prefix + selected + suffix);
            et.setSelection(start + prefix.length(), end + prefix.length());
        }
    }

    /**
     * Inserts a Markdown link: [texto](url).
     * If text is selected, wraps it as [selected](url) and selects "url".
     */
    public static void insertLink(EditText et) {
        Editable text = et.getText();
        if (text == null) return;

        int rawStart = Math.max(0, et.getSelectionStart());
        int rawEnd = Math.max(0, et.getSelectionEnd());
        int start = Math.min(rawStart, rawEnd);
        int end = Math.max(rawStart, rawEnd);

        et.requestFocus();
        if (start == end) {
            String insert = "[texto](url)";
            text.insert(start, insert);
            et.setSelection(start + 1, start + 6); // select "texto"
        } else {
            CharSequence selected = text.subSequence(start, end);
            String insert = "[" + selected + "](url)";
            text.replace(start, end, insert);
            int urlStart = start + 1 + selected.length() + 2;
            et.setSelection(urlStart, urlStart + 3); // select "url"
        }
    }

    /**
     * Prefixes the current line (or all lines covered by the selection) with the given
     * Markdown prefix (e.g. "# ", "## ", "### ", "- ", "1. ", "- [ ] ", "> ").
     */
    public static void applyLinePrefix(EditText et, String prefix) {
        Editable text = et.getText();
        if (text == null) return;

        int rawStart = Math.max(0, et.getSelectionStart());
        int rawEnd = Math.max(0, et.getSelectionEnd());
        int start = Math.min(rawStart, rawEnd);
        int end = Math.max(rawStart, rawEnd);

        String full = text.toString();
        int lineStart = full.lastIndexOf('\n', Math.max(0, start - 1));
        lineStart = (lineStart == -1) ? 0 : lineStart + 1;

        et.requestFocus();
        if (start == end) {
            text.insert(lineStart, prefix);
            et.setSelection(start + prefix.length());
            return;
        }

        // Multi-line selection: apply prefix to each line in range
        String block = full.substring(lineStart, end);
        String[] lines = block.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            if ("1. ".equals(prefix)) {
                sb.append(i + 1).append(". ").append(lines[i]);
            } else {
                sb.append(prefix).append(lines[i]);
            }
        }
        text.replace(lineStart, end, sb.toString());
        et.setSelection(lineStart, lineStart + sb.length());
    }
}
