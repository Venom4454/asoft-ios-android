package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * The one dialog macOS's Set up shows before it downloads anything: the Mac's account (HostedMacAccount). Full name, account name (the
 * form fills it in from the full name until the user writes their own: HostedAccountFields), password twice, "Log in automatically". What
 * is wrong is said in plain words under the fields (HostedMacAccount.problem); a password never leaves this class except as the char[]
 * HostedMacAccount.make takes and wipes: not in a String that is kept, a log, an Intent, a record or a notification, and the window
 * is secure (no screenshot of it). The account is written to files/hostedmac/account.json (owner-only) off the UI thread, and only then
 * does @saved run. All the words are HostedAccountFields'.
 */
final class HostedAccountDialog {
    private HostedAccountDialog() {}

    static void ask(Activity a, File root, Runnable saved) {
        final HostedAccountFields fields = new HostedAccountFields();
        final boolean[] filling = {false};
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 22);
        col.setPadding(pad, Ui.dp(a, 8), pad, 0);
        col.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);

        final EditText real = field(a, col, HostedAccountFields.FULL_NAME,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        final EditText name = field(a, col, HostedAccountFields.ACCOUNT_NAME, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final EditText pw = field(a, col, HostedAccountFields.PASSWORD, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final EditText again = field(a, col, HostedAccountFields.AGAIN, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        real.addTextChangedListener(new Watcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String put = fields.fullNameChanged(s.toString());
                if (put != null) {
                    filling[0] = true;
                    name.setText(put);
                    filling[0] = false;
                }
            }
        });
        name.addTextChangedListener(new Watcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (!filling[0]) {
                    fields.nameTyped(s.toString());
                }
            }
        });

        final Switch auto = new Switch(a);
        auto.setText(HostedAccountFields.AUTO_LOGIN);
        auto.setTextSize(15);
        auto.setChecked(true);
        int[][] states = {{android.R.attr.state_checked}, {}};
        auto.setThumbTintList(new ColorStateList(states, new int[] {Color.WHITE, 0xffd0d0d0}));
        auto.setTrackTintList(new ColorStateList(states, new int[] {0xff30d158, 0xff48484a}));
        col.addView(auto, Ui.top(Ui.dp(a, 10)));

        TextView note = Ui.text(a, col, HostedAccountFields.PASSWORD_NOTE, 12.5f, Ui.DIM);
        note.setPadding(0, Ui.dp(a, 8), 0, 0);
        final TextView error = Ui.text(a, col, "", 13.5f, Ui.RED);
        error.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 4));

        final AlertDialog d = new AlertDialog.Builder(a)
                .setTitle(HostedAccountFields.TITLE)
                .setView(col)
                .setPositiveButton(HostedAccountFields.OK, null)
                .setNegativeButton(HostedAccountFields.CANCEL, null)
                .create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(x -> {
            pw.getText().clear();
            again.getText().clear();
        });
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String fullName = real.getText().toString(), account = name.getText().toString().trim();
            char[] p1 = chars(pw), p2 = chars(again);
            String why = HostedMacAccount.problem(fullName, account, p1, p2);
            if (why != null) {
                Arrays.fill(p1, '\0');
                Arrays.fill(p2, '\0');
                error.setText(why);
                return;
            }
            error.setText(R.string.hosted_account_making_status);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            boolean login = auto.isChecked();
            new Thread(() -> {
                String bad = null;
                try {
                    // (make wipes both passwords whatever happens; the 50,000 rounds of PBKDF2 are off the UI thread)
                    HostedMacAccount.make(fullName, account, p1, p2, login, new SecureRandom()).write(HostedMacAccount.file(root));
                } catch (HostedMacAccount.Refused e) {
                    bad = e.getMessage();
                } catch (IOException | RuntimeException e) {
                    bad = a.getString(R.string.hosted_account_save_failed_error, e.getMessage());
                }
                String shown = bad;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) {
                        return;
                    }
                    if (shown != null) {
                        error.setText(shown);
                        d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        return;
                    }
                    d.dismiss();
                    saved.run();
                });
            }, "setup-hosted-account").start();
        }));
        d.show();
    }

    private static EditText field(Context c, LinearLayout to, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        // (setSingleLine puts its own transformation in: after setInputType it takes a password field's dots away)
        e.setSingleLine(true);
        e.setInputType(type);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_NEXT);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        to.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    /** The field's text as a char[] the caller wipes: no String is made of it. */
    private static char[] chars(EditText e) {
        Editable t = e.getText();
        char[] out = new char[t.length()];
        t.getChars(0, out.length, out, 0);
        return out;
    }

    private abstract static class Watcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }
    }
}
