package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;
import java.util.TimeZone;

import org.junit.Test;

/** All SMS below are made up; formats follow common Indian bank and wallet messages. */
public class SmsParserTest {

    private static final long T = 1_798_000_000_000L;

    private static SmsParser.Payment ok(String sms) {
        SmsParser.Result r = SmsParser.parse(sms, T);
        assertNotNull("expected a payment, skipped because: " + r.skipReason, r.payment);
        return r.payment;
    }

    private static void skipped(String sms, String reason) {
        SmsParser.Result r = SmsParser.parse(sms, T);
        assertNull(r.payment);
        assertEquals(reason, r.skipReason);
    }

    @Test public void hdfcMultiline() {
        SmsParser.Payment p = ok("Sent Rs.389.00\nFrom HDFC Bank A/C *1234\nTo ZOMATO\nOn 24/12/26\nRef 612345678901\n"
                + "Not You?\nCall 18002586161/SMS BLOCK UPI to 7308080808");
        assertEquals(38900, p.amountPaise);
        assertEquals("ZOMATO", p.merchant);
        assertEquals("612345678901", p.refNo);
        assertEquals(T, p.timeMs);
    }

    @Test public void sbiDebitedByWithoutCurrency() {
        SmsParser.Payment p = ok("Dear UPI user A/C X5678 debited by 250.0 on date 24Dec26 trf to SWIGGY Refno "
                + "435612345678. If not u? call 1800111109. -SBI");
        assertEquals(25000, p.amountPaise);
        assertEquals("SWIGGY", p.merchant);
        assertEquals("435612345678", p.refNo);
    }

    @Test public void iciciMerchantCreditedIsStillADebit() {
        SmsParser.Payment p = ok("ICICI Bank Acct XX901 debited for Rs 1,240.50 on 23-Dec-26; BLINKIT credited. "
                + "UPI:612398765432. Call 18002662 for dispute. SMS BLOCK 901 to 9215676766.");
        assertEquals(124050, p.amountPaise);
        assertEquals("BLINKIT", p.merchant);
        assertEquals("612398765432", p.refNo);
    }

    @Test public void axisP2mLine() {
        SmsParser.Payment p = ok("INR 560.00 debited\nA/c no. XX3456\n24-12-26, 21:14:05\nUPI/P2M/612311112222/"
                + "RAMESHWARAM CAFE\nNot you? SMS BLOCKUPI Cust ID to 919951860002\nAxis Bank");
        assertEquals(56000, p.amountPaise);
        assertEquals("RAMESHWARAM CAFE", p.merchant);
        assertEquals("612311112222", p.refNo);
    }

    @Test public void kotakToVpa() {
        SmsParser.Payment p = ok("Sent Rs.120.00 from Kotak Bank AC X7890 to q827364@ybl on 24-12-26.UPI Ref "
                + "612355556666. Not you, https://kotak.com/KBANKT/Fraud");
        assertEquals(12000, p.amountPaise);
        assertEquals("q827364@ybl", p.merchant);
        assertEquals("q827364@ybl", p.upiId);
        assertEquals("612355556666", p.refNo);
    }

    @Test public void phonePeWalletNeverReadsBalanceAsAmount() {
        SmsParser.Payment p = ok("Paid Rs.199 to Uber India from PhonePe Wallet. Wallet balance Rs.1,245.50. "
                + "Txn ID T2612241234.");
        assertEquals(19900, p.amountPaise);
        assertEquals("Uber India", p.merchant);
        assertEquals("T2612241234", p.refNo);
    }

    @Test public void balanceBeforeAmount() {
        SmsParser.Payment p = ok("Avl Bal: Rs 12,450.00. A/c XX12 debited by Rs.89.00 for UPI txn to BMTC BUS. "
                + "Ref 612344445555");
        assertEquals(8900, p.amountPaise);
        assertEquals("BMTC BUS", p.merchant);
    }

    @Test public void nameWithVpaInBrackets() {
        SmsParser.Payment p = ok("Rs.75.00 paid to auto rickshaw (manju.k@okaxis) via UPI. Avl Bal Rs 5,432.10. "
                + "UPI Ref:612377778888 -PNB");
        assertEquals(7500, p.amountPaise);
        assertEquals("auto rickshaw", p.merchant);
        assertEquals("manju.k@okaxis", p.upiId);
        assertEquals("612377778888", p.refNo);
    }

    @Test public void rupeeSymbolAndCardSpend() {
        SmsParser.Payment p = ok("₹2,499 spent on HDFC Bank Card x1234 at AMAZON on 2026-12-20:14:02:11. "
                + "Avl Lmt ₹48,201. Not you? Call 18002586161");
        assertEquals(249900, p.amountPaise);
        assertEquals("AMAZON", p.merchant);
    }

    @Test public void skipsOtp() {
        skipped("123456 is your OTP for UPI transaction of Rs 500 to ZOMATO. Do not share it with anyone. -HDFC", "otp");
    }

    @Test public void skipsCredit() {
        skipped("Rs.1500.00 credited to A/c XX1234 from rohit@okicici. UPI Ref 612300001111 -SBI", "not a debit");
    }

    @Test public void skipsFailed() {
        skipped("Your UPI transaction of Rs.450 to SWIGGY has failed. Amount if debited will be reversed. "
                + "Ref 612399990000", "failed");
    }

    @Test public void skipsCollectRequest() {
        skipped("ZOMATO has requested Rs 389 via UPI. Approve in your UPI app. Ignore if not you.", "collect request");
    }

    @Test public void skipsRefund() {
        skipped("Refund of Rs 389.00 for your Zomato order has been credited to A/c XX1234.", "refund");
    }

    @Test public void skipsPromo() {
        skipped("Get 50% off up to Rs 100 on your next Zomato order! Use code YUMMY.", "not a debit");
    }

    @Test public void amountWithPaise() {
        assertEquals(100001, SmsParser.amountPaise("debited INR 1,000.01 to X"));
    }

    @Test public void monthStartIsFirstAtMidnight() {
        TimeZone ist = TimeZone.getTimeZone("Asia/Kolkata");
        Calendar c = Calendar.getInstance(ist);
        c.set(2026, Calendar.DECEMBER, 24, 17, 45, 12);
        c.set(Calendar.MILLISECOND, 999);
        long start = SmsParser.monthStartMillis(c.getTimeInMillis(), ist);
        Calendar s = Calendar.getInstance(ist);
        s.setTimeInMillis(start);
        assertEquals(1, s.get(Calendar.DAY_OF_MONTH));
        assertEquals(Calendar.DECEMBER, s.get(Calendar.MONTH));
        assertEquals(0, s.get(Calendar.HOUR_OF_DAY));
        assertEquals(0, s.get(Calendar.MINUTE));
        assertEquals(0, s.get(Calendar.SECOND));
        assertEquals(0, s.get(Calendar.MILLISECOND));
    }

    @Test public void monthStartGoesBackAcrossYear() {
        TimeZone ist = TimeZone.getTimeZone("Asia/Kolkata");
        Calendar c = Calendar.getInstance(ist);
        c.set(2027, Calendar.JANUARY, 15, 9, 0, 0);
        Calendar s = Calendar.getInstance(ist);
        s.setTimeInMillis(SmsParser.monthStartMillis(c.getTimeInMillis(), ist, 2));
        assertEquals(2026, s.get(Calendar.YEAR));
        assertEquals(Calendar.NOVEMBER, s.get(Calendar.MONTH));
        assertEquals(1, s.get(Calendar.DAY_OF_MONTH));
        assertEquals(0, s.get(Calendar.HOUR_OF_DAY));
    }

    @Test public void bankSenders() {
        assertTrue(SmsParser.looksLikeBankSender("VM-HDFCBK"));
        assertTrue(SmsParser.looksLikeBankSender("AD-SBIUPI-S"));
        assertFalse(SmsParser.looksLikeBankSender("+919876543210"));
        assertFalse(SmsParser.looksLikeBankSender("9876543210"));
    }
}
