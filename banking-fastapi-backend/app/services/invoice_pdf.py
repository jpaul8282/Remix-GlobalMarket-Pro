from __future__ import annotations

from typing import Mapping

from app.storage.billing_repository import InvoiceRecord


def _pdf_escape(text: str) -> str:
    return text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")


def _format_minor(amount_minor: int, currency: str, minor_unit_decimals: Mapping[str, int]) -> str:
    decimals = minor_unit_decimals.get(currency.upper(), 2)
    if decimals == 0:
        return f"{currency.upper()} {amount_minor}"
    divisor = 10 ** decimals
    whole = amount_minor // divisor
    frac = amount_minor % divisor
    return f"{currency.upper()} {whole}.{frac:0{decimals}d}"


def generate_invoice_pdf(
    invoice: InvoiceRecord,
    *,
    plan_name: str,
    customer_email: str,
    minor_unit_decimals: Mapping[str, int] | None = None,
) -> bytes:
    """Generate a valid PDF 1.4 invoice with itemized VAT lines directly in-app."""
    decimals_map = minor_unit_decimals or {"EUR": 2, "USD": 2, "GBP": 2, "JPY": 0, "KWD": 3}
    vat_pct = invoice.vat_bps / 100.0

    lines = [
        f"GlobalMarket Banking - Tax Invoice",
        f"Invoice Number: {invoice.invoice_number}",
        f"Status: {invoice.status.upper()}",
        f"Issued At: {invoice.issued_at.strftime('%Y-%m-%d %H:%M UTC')}",
        f"Customer: {customer_email}",
        f"Subscription ID: {invoice.subscription_id}",
        f"------------------------------------------------------------",
        f"Line Item: {plan_name} Subscription",
        f"Subtotal (excl. VAT): {_format_minor(invoice.subtotal_minor, invoice.currency, decimals_map)}",
        f"VAT ({vat_pct:.2f}%): {_format_minor(invoice.vat_minor, invoice.currency, decimals_map)}",
        f"Total Amount Due: {_format_minor(invoice.total_minor, invoice.currency, decimals_map)}",
        f"------------------------------------------------------------",
        f"Payment Order Ref: {invoice.payment_order_id or 'N/A'}",
    ]

    stream_cmds: list[str] = ["BT", "/F1 11 Tf", "50 750 Td", "16 TL"]
    for idx, line in enumerate(lines):
        if idx == 0:
            stream_cmds.append(f"({_pdf_escape(line)}) Tj")
        else:
            stream_cmds.append(f"T* ({_pdf_escape(line)}) Tj")
    stream_cmds.append("ET")
    content_stream = "\n".join(stream_cmds).encode("latin-1", errors="replace")

    objects: list[bytes] = [
        b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
        b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
        (
            b"3 0 obj\n"
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
            b"/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\n"
            b"endobj\n"
        ),
        b"4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
        (
            f"5 0 obj\n<< /Length {len(content_stream)} >>\nstream\n".encode("ascii")
            + content_stream
            + b"\nendstream\nendobj\n"
        ),
    ]

    header = b"%PDF-1.4\n"
    buf = bytearray(header)
    offsets: list[int] = [0]
    for obj in objects:
        offsets.append(len(buf))
        buf.extend(obj)

    xref_pos = len(buf)
    buf.extend(f"xref\n0 {len(objects) + 1}\n".encode("ascii"))
    buf.extend(b"0000000000 65535 f \n")
    for off in offsets[1:]:
        buf.extend(f"{off:010d} 00000 n \n".encode("ascii"))

    buf.extend(
        (
            f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\n"
            f"startxref\n{xref_pos}\n%%EOF\n"
        ).encode("ascii")
    )
    return bytes(buf)
