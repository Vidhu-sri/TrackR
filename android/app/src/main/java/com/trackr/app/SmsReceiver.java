package com.trackr.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * New payment SMS. From PaymentZeroFin's SMSReceiver (its parsing was commented out); now it joins
 * multi-part messages, parses on the phone, saves the location if allowed, and queues only the fields.
 */
public class SmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null) return;
        Map<String, StringBuilder> bySender = new LinkedHashMap<>();
        long time = System.currentTimeMillis();
        for (SmsMessage m : parts) {
            if (m == null) continue;
            String from = m.getDisplayOriginatingAddress();
            bySender.computeIfAbsent(from, k -> new StringBuilder()).append(m.getMessageBody());
            time = m.getTimestampMillis();
        }
        final long t = time;
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        Sync.run(() -> {
            try {
                int n = 0;
                for (Map.Entry<String, StringBuilder> e : bySender.entrySet()) {
                    if (Sync.handleSms(app, e.getKey(), e.getValue().toString(), t, true) != null) n++;
                }
                if (n > 0) {
                    Log.i(Sync.TAG, "payment SMS queued");
                    Sync.flush(app);
                }
            } finally {
                pending.finish();
            }
        });
    }
}
