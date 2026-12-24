package com.trackr.app;

import java.util.Calendar;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses a bank / wallet SMS into a UPI payment, on the phone. Only the parsed fields
 * (amount, merchant or UPI ID, time, reference number) ever leave the device, never the SMS text.
 *
 * Started from PaymentZeroFin's SMSParser (amount regex, "upi" + "sent/paid" filter) and fixes its
 * two known bugs: the month start kept the current time of day, and PhonePe wallet SMS that show a
 * balance could be read as the amount.
 *
 * Pure Java (no Android classes) so it runs in JVM unit tests.
 */
public final class SmsParser {

    private SmsParser() {}

    public static final class Payment {
        public final long amountPaise;
        public final String merchant;
        public final String upiId;   // may be null
        public final String refNo;   // may be null
        public final long timeMs;

        Payment(long amountPaise, String merchant, String upiId, String refNo, long timeMs) {
            this.amountPaise = amountPaise;
            this.merchant = merchant;
            this.upiId = upiId;
            this.refNo = refNo;
            this.timeMs = timeMs;
        }
    }

    /** Either a payment, or why the SMS was skipped. */
    public static final class Result {
        public final Payment payment;
        public final String skipReason;

        private Result(Payment p, String reason) {
            payment = p;
            skipReason = reason;
        }

        static Result ok(Payment p) { return new Result(p, null); }
        static Result skip(String why) { return new Result(null, why); }
    }

    private static final int F = Pattern.CASE_INSENSITIVE;
    private static final Pattern OTP = Pattern.compile("\\b(otp|one[- ]time password|verification code|secret code)\\b", F);
    private static final Pattern FAILED = Pattern.compile(
            "\\b(failed|failure|declined|unsuccessful|reversed|could not be processed|not processed|cancelled)\\b", F);
    private static final Pattern REQUEST = Pattern.compile("\\b(has requested|requested (money|rs|inr)|collect request|is requesting)\\b", F);
    private static final Pattern REFUND = Pattern.compile("\\brefund(ed)?\\b|\\bcashback\\b", F);
    private static final Pattern DEBIT = Pattern.compile(
            "\\b(debited|sent|paid|spent|debit|withdrawn|purchase|trf to|transferred to)\\b", F);

    /** A money amount with a currency marker, or SBI's "debited by 250.0" with none. */
    private static final Pattern AMOUNT = Pattern.compile(
            "(?:rs\\.?|inr|₹)\\s*([\\d,]+(?:\\.\\d{1,2})?)|(?:debited (?:by|for|with))\\s+([\\d,]+(?:\\.\\d{1,2})?)", F);
    /** Words that mean the following number is a balance or a limit, not the amount paid. */
    private static final Pattern BALANCE_BEFORE = Pattern.compile(
            "(bal|balance|avl|avbl|available|limit|outstanding)[^\\d]{0,12}$", F);

    private static final Pattern VPA = Pattern.compile("\\b([a-z0-9][a-z0-9._\\-]{1,60}@[a-z][a-z0-9]{1,20})\\b", F);
    private static final Pattern P2M = Pattern.compile("UPI/P2[MA]/(\\d{9,18})/([^/\\n]{2,40})", F);
    private static final Pattern CREDITED_PARTY = Pattern.compile(";\\s*([A-Za-z0-9&'.\\- ]{2,40}?)\\s+credited", F);
    private static final String END =
            "(?=\\s+(?:on|via|from|ref|refno|upi|using|txn|for|dated|at)\\b|\\s*[.(;,\\n]|\\s*$)";
    private static final Pattern TO = Pattern.compile(
            "\\b(?:paid to|trf to|transferred to|to|towards)\\s+([A-Za-z0-9@&'._\\- ]{2,40}?)" + END, F);
    private static final Pattern AT = Pattern.compile("\\bat\\s+([A-Za-z0-9&'._\\- ]{2,40}?)" + END, F);
    private static final Pattern REF = Pattern.compile(
            "(?:upi\\s*ref(?:\\.|erence)?(?:\\s*no\\.?)?|ref(?:erence)?\\s*no\\.?|refno|ref|rrn|upi|txn\\s*id|txnid|utr)"
                    + "[\\s.:#-]*([A-Z]?\\d{9,18})", F);

    public static Result parse(String body, long timeMs) {
        if (body == null || body.trim().isEmpty()) return Result.skip("empty");
        String text = body.replace('\r', '\n');
        if (OTP.matcher(text).find()) return Result.skip("otp");
        if (FAILED.matcher(text).find()) return Result.skip("failed");
        if (REQUEST.matcher(text).find()) return Result.skip("collect request");
        if (REFUND.matcher(text).find()) return Result.skip("refund");
        if (!DEBIT.matcher(text).find()) return Result.skip("not a debit");

        long amount = amountPaise(text);
        if (amount <= 0) return Result.skip("no amount");

        String upi = null;
        Matcher v = VPA.matcher(text);
        while (v.find()) {
            String cand = v.group(1);
            if (!cand.toLowerCase().contains(".com") && !cand.toLowerCase().startsWith("www")) {
                upi = cand.toLowerCase();
                break;
            }
        }
        String merchant = merchant(text);
        if (merchant == null) merchant = upi;
        if (merchant == null) return Result.skip("no merchant");
        return Result.ok(new Payment(amount, merchant, upi, ref(text), timeMs));
    }

    static long amountPaise(String text) {
        Matcher m = AMOUNT.matcher(text);
        while (m.find()) {
            String before = text.substring(Math.max(0, m.start() - 24), m.start());
            if (BALANCE_BEFORE.matcher(before).find()) continue;  // "Avl Bal Rs 5,432" is not what you paid
            String num = m.group(1) != null ? m.group(1) : m.group(2);
            num = num.replace(",", "");
            if (num.isEmpty() || num.equals(".")) continue;
            try {
                return Math.round(Double.parseDouble(num) * 100);
            } catch (NumberFormatException ignored) {
                // try the next amount
            }
        }
        return 0;
    }

    static String merchant(String text) {
        Matcher m = P2M.matcher(text);
        if (m.find()) return clean(m.group(2));
        m = CREDITED_PARTY.matcher(text);
        if (m.find() && good(m.group(1))) return clean(m.group(1));
        m = TO.matcher(text);
        while (m.find()) {
            String c = m.group(1);
            Matcher v = VPA.matcher(text.substring(m.start(1)));
            if (v.lookingAt()) return v.group(1).toLowerCase();
            if (good(c)) return clean(c);
        }
        m = AT.matcher(text);
        while (m.find()) {
            if (good(m.group(1))) return clean(m.group(1));
        }
        return null;
    }

    /** Rejects phone numbers, account words and other non-merchant captures. */
    private static boolean good(String c) {
        if (c == null) return false;
        String s = c.trim().toLowerCase();
        if (s.length() < 2) return false;
        if (s.matches("[\\d\\s+\\-]+")) return false;  // "SMS BLOCK to 7308080808"
        return !s.matches("(your|you|the|a/?c|ac|acct|account|bank|beneficiary|mobile|dispute)\\b.*");
    }

    private static String clean(String s) {
        return s.trim().replaceAll("\\s{2,}", " ");
    }

    static String ref(String text) {
        Matcher m = P2M.matcher(text);
        if (m.find()) return m.group(1);
        m = REF.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** 1st of the month at 00:00:00.000 in the given zone: never the current time of day. */
    public static long monthStartMillis(long nowMs, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(nowMs);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 1st of the month `monthsBack` months ago at 00:00 (0 = this month). */
    public static long monthStartMillis(long nowMs, TimeZone tz, int monthsBack) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(monthStartMillis(nowMs, tz));
        c.add(Calendar.MONTH, -monthsBack);
        return c.getTimeInMillis();
    }

    /** Bank SMS come from alphanumeric senders (VM-HDFCBK); skip personal numbers. */
    public static boolean looksLikeBankSender(String sender) {
        if (sender == null) return true;
        String s = sender.replace(" ", "");
        return !s.matches("\\+?\\d{7,15}");
    }
}
