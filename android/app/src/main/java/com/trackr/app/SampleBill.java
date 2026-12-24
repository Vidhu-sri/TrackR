package com.trackr.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * A made-up restaurant bill as a one-page PDF, built by hand (no library).
 * Totals: items 2,640 - discount 190 + service 60 + GST 85 + liquor VAT 150 + tip 100 = 2,845.
 * Ported from backend/app/samplebill.py.
 */
public final class SampleBill {
    public static final long TOTAL_PAISE = 284500;

    private SampleBill() {}

    static Object[][] lines(String date) {
        return new Object[][]{
                {"Copper Lantern Kitchen & Bar", 16},
                {"12, 100 Feet Road, Indiranagar, Bengaluru", 10},
                {"GSTIN 29ABCDE1234F1Z5   Bill No: CL-20481", 10},
                {"Date: " + date + "   Time: 21:47   Table: 7", 10},
                {"", 10},
                {"Item                        Qty       Amount", 11},
                {"--------------------------------------------", 11},
                {"Paneer Tikka                  1       320.00", 11},
                {"Chicken Ghee Roast            1       420.00", 11},
                {"Dal Makhani                   1       280.00", 11},
                {"Butter Naan                   4       240.00", 11},
                {"Mutton Biryani                1       450.00", 11},
                {"Fresh Lime Soda               2       180.00", 11},
                {"Kingfisher Pint               3       750.00", 11},
                {"--------------------------------------------", 11},
                {"Sub Total                             2640.00", 11},
                {"Discount (10% on food)               -190.00", 11},
                {"Service Charge                         60.00", 11},
                {"CGST 2.5% on food                      42.50", 11},
                {"SGST 2.5% on food                      42.50", 11},
                {"VAT on Liquor 20%                     150.00", 11},
                {"Tip                                   100.00", 11},
                {"--------------------------------------------", 11},
                {"GRAND TOTAL                    Rs. 2845.00", 13},
                {"", 10},
                {"Paid via UPI. Thank you, visit again!", 10},
        };
    }

    static String esc(String s) {
        return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
    }

    /** The bill dated on the day of {@code dayMs} (India time). */
    public static byte[] build(long dayMs) {
        SimpleDateFormat f = new SimpleDateFormat("dd/MM/yyyy", Locale.US);
        f.setTimeZone(Money.IST);
        int y = 800;
        StringBuilder ops = new StringBuilder();
        for (Object[] l : lines(f.format(new Date(dayMs)))) {
            String text = (String) l[0];
            int size = (Integer) l[1];
            if (!text.isEmpty()) {
                if (ops.length() > 0) ops.append('\n');
                ops.append("BT /F1 ").append(size).append(" Tf 60 ").append(y).append(" Td (").append(esc(text)).append(") Tj ET");
            }
            y -= size + 9;
        }
        byte[] stream = ops.toString().getBytes(StandardCharsets.ISO_8859_1);
        List<byte[]> objs = new ArrayList<>();
        objs.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
        objs.add(ascii("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"));
        objs.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>"));
        objs.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>"));
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        s.write(ascii("<< /Length " + stream.length + " >>\nstream\n"), 0, ascii("<< /Length " + stream.length + " >>\nstream\n").length);
        s.write(stream, 0, stream.length);
        byte[] end = ascii("\nendstream");
        s.write(end, 0, end.length);
        objs.add(s.toByteArray());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        put(out, "%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objs.size(); i++) {
            offsets.add(out.size());
            put(out, (i + 1) + " 0 obj\n");
            out.write(objs.get(i), 0, objs.get(i).length);
            put(out, "\nendobj\n");
        }
        int xref = out.size();
        put(out, "xref\n0 " + (objs.size() + 1) + "\n0000000000 65535 f \n");
        for (int off : offsets) put(out, String.format(Locale.US, "%010d 00000 n \n", off));
        put(out, "trailer\n<< /Size " + (objs.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static void put(ByteArrayOutputStream o, String s) {
        byte[] b = ascii(s);
        o.write(b, 0, b.length);
    }
}
