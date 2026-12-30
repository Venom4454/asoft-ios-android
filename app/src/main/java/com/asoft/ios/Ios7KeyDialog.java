package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;

/** Asks for the key of iOS 7.1.2's disk image and keeps it for the setup (Ios7Key). The field is not saved, suggested or filled in. */
final class Ios7KeyDialog {
    private Ios7KeyDialog() {}

    static void ask(Activity a, File root, Runnable saved) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 22);
        col.setPadding(pad, Ui.dp(a, 8), pad, 0);
        col.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        Ui.text(a, col, a.getString(R.string.ios7_key_body, Ios7Key.FORM), 13.5f, Ui.DIM);
        EditText key = new EditText(a);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setSaveEnabled(false);
        col.addView(key, Ui.top(Ui.dp(a, 10)));
        TextView error = Ui.text(a, col, "", 13.5f, Ui.RED);
        error.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 4));
        AlertDialog d = new AlertDialog.Builder(a)
                .setTitle(R.string.ios7_key_title)
                .setView(col)
                .setPositiveButton(R.string.setup_title, null)
                .setNegativeButton(R.string.common_cancel, null)
                .setNeutralButton(R.string.ios7_key_find_button, null)
                .create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnShowListener(x -> {
            // (set here, not in the builder: the dialog must still be there when the user comes back with the key)
            d.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Ios7Key.PAGE)));
                } catch (ActivityNotFoundException e) {
                    error.setText(a.getString(R.string.ios7_key_no_browser_error, Ios7Key.PAGE));
                }
            });
            d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (Ios7Key.clean(key.getText().toString()) == null) {
                    error.setText(Ios7Key.FORM);
                    return;
                }
                try {
                    Ios7Key.store(root, key.getText().toString());
                } catch (IOException e) {
                    error.setText(e.getMessage());
                    return;
                }
                key.setText("");
                d.dismiss();
                saved.run();
            });
        });
        d.show();
    }
}
