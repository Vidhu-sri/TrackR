package com.trackr.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * DEBUG BUILDS ONLY. Paste a made-up bank SMS to test parsing, storing, labels and the nudge
 * without making real payments. Nothing here reads the real SMS inbox.
 */
public class TestSmsActivity extends Activity {
    private static final String[] SAMPLES = {
            "Sent Rs.389.00\nFrom HDFC Bank A/C *1234\nTo ZOMATO\nOn 24/12/26\nRef %s\nNot You? Call 18002586161",
            "Dear UPI user A/C X5678 debited by 452.0 on date 24Dec26 trf to SWIGGY Refno %s. If not u? call 1800111109. -SBI",
            "Paid Rs.240 to Blinkit from PhonePe Wallet. Wallet balance Rs.1,245.50. Txn ID T%s.",
            "INR 180.00 debited\nA/c no. XX3456\nUPI/P2M/%s/SRI SAGAR DARSHINI\nAxis Bank",
            "123456 is your OTP for UPI transaction of Rs 500 to ZOMATO. Do not share. Ref %s",
    };
    private EditText sender, body;
    private TextView out;

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView sv = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(24), dp(18), dp(24));
        sv.addView(l);
        setContentView(sv);

        TextView h = new TextView(this);
        h.setText("Paste test SMS (debug)");
        h.setTextSize(24);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(Color.parseColor("#15201C"));
        l.addView(h);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"HDFC Zomato", "SBI Swiggy", "Wallet", "Axis cafe", "OTP"};
        for (int i = 0; i < SAMPLES.length; i++) {
            final int k = i;
            Button b = new Button(this);
            b.setText(names[i]);
            b.setAllCaps(false);
            b.setTextSize(12);
            b.setOnClickListener(v -> body.setText(String.format(SAMPLES[k], String.valueOf(612000000000L
                    + (System.currentTimeMillis() % 999999999L)))));
            chips.addView(b);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.addView(chips);
        l.addView(hs);

        sender = new EditText(this);
        sender.setHint("Sender");
        sender.setText("VM-HDFCBK");
        l.addView(sender);
        body = new EditText(this);
        body.setHint("SMS text");
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        body.setMinLines(5);
        l.addView(body);

        Button parse = new Button(this);
        parse.setText("Parse only");
        parse.setOnClickListener(v -> showParse());
        l.addView(parse);

        Button send = new Button(this);
        send.setText("Add as a payment (now)");
        send.setOnClickListener(v -> addPayment());
        l.addView(send);

        Button nudgeZ = new Button(this);
        nudgeZ.setText("Show the Zomato nudge now");
        nudgeZ.setOnClickListener(v -> NudgeOverlay.show(this, "com.application.zomato"));
        l.addView(nudgeZ);

        Button nudgeG = new Button(this);
        nudgeG.setText("Show the Google Pay nudge now");
        nudgeG.setOnClickListener(v -> NudgeOverlay.show(this, "com.google.android.apps.nbu.paisa.user"));
        l.addView(nudgeG);

        Button nudgeB = new Button(this);
        nudgeB.setText("Show the Blinkit nudge now");
        nudgeB.setOnClickListener(v -> NudgeOverlay.show(this, "com.grofers.customerapp"));
        l.addView(nudgeB);

        out = new TextView(this);
        out.setTextSize(15);
        out.setTextColor(Color.parseColor("#15201C"));
        out.setPadding(0, dp(12), 0, 0);
        l.addView(out);
    }

    private void showParse() {
        SmsParser.Result r = SmsParser.parse(body.getText().toString(), System.currentTimeMillis());
        if (r.payment == null) {
            out.setText("Skipped: " + r.skipReason);
            return;
        }
        SmsParser.Payment p = r.payment;
        out.setText("Amount: ₹" + (p.amountPaise / 100.0) + "\nMerchant: " + p.merchant + "\nUPI ID: " + p.upiId
                + "\nRef: " + p.refNo + "\n\nOnly these fields are stored, on this phone. Never the SMS text.");
    }

    private void addPayment() {
        showParse();
        String s = sender.getText().toString(), b = body.getText().toString();
        long now = System.currentTimeMillis();
        Sync.run(() -> {
            boolean added = Sync.handleSms(this, s, b, now, true);
            runOnUiThread(() -> Toast.makeText(this, added
                    ? "Added. Prism labels it and new nudge lines follow in a few seconds."
                    : "Not added (skipped, duplicate or personal sender)", Toast.LENGTH_LONG).show());
        });
    }
}
