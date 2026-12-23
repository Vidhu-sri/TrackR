"""A made-up restaurant bill as a PDF, built with the standard library only.

Totals: items 2,640 - discount 190 + service 60 + GST 85 + liquor VAT 150 + tip 100 = 2,845.
"""
from datetime import date

TOTAL_PAISE = 284500


def lines(d: date):
    date_str = d.strftime("%d/%m/%Y")
    return [
    ("Copper Lantern Kitchen & Bar", 16),
    ("12, 100 Feet Road, Indiranagar, Bengaluru", 10),
    ("GSTIN 29ABCDE1234F1Z5   Bill No: CL-20481", 10),
    (f"Date: {date_str}   Time: 21:47   Table: 7", 10),
    ("", 10),
    ("Item                        Qty       Amount", 11),
    ("--------------------------------------------", 11),
    ("Paneer Tikka                  1       320.00", 11),
    ("Chicken Ghee Roast            1       420.00", 11),
    ("Dal Makhani                   1       280.00", 11),
    ("Butter Naan                   4       240.00", 11),
    ("Mutton Biryani                1       450.00", 11),
    ("Fresh Lime Soda               2       180.00", 11),
    ("Kingfisher Pint               3       750.00", 11),
    ("--------------------------------------------", 11),
    ("Sub Total                             2640.00", 11),
    ("Discount (10% on food)               -190.00", 11),
    ("Service Charge                         60.00", 11),
    ("CGST 2.5% on food                      42.50", 11),
    ("SGST 2.5% on food                      42.50", 11),
    ("VAT on Liquor 20%                     150.00", 11),
    ("Tip                                   100.00", 11),
    ("--------------------------------------------", 11),
    ("GRAND TOTAL                    Rs. 2845.00", 13),
    ("", 10),
    ("Paid via UPI. Thank you, visit again!", 10),
]


def pdf_escape(s):
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")


def build(d: date) -> bytes:
    y = 800
    ops = []
    for text, size in lines(d):
        if text:
            ops.append(f"BT /F1 {size} Tf 60 {y} Td ({pdf_escape(text)}) Tj ET")
        y -= size + 9
    stream = "\n".join(ops).encode("latin-1")
    objs = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>",
        b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream",
    ]
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, o in enumerate(objs, 1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n".encode() + o + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode()
    for off in offsets:
        out += f"{off:010d} 00000 n \n".encode()
    out += f"trailer\n<< /Size {len(objs)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    return bytes(out)


