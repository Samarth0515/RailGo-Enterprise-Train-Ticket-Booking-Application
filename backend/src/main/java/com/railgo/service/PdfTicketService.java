package com.railgo.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.railgo.dto.BookingDto;
import com.railgo.dto.PaymentDto;
import com.railgo.entity.BookingStatus;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.format.DateTimeFormatter;

@Service
public class PdfTicketService {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd MMMM yyyy");
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm");

    public byte[] generateTicketPdf(BookingDto.BookingResponse booking) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 36, 36, 36, 36);

        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            if (booking.getStatus() == BookingStatus.CANCELLED) {
                writer.setPageEvent(new CancelledWatermarkEvent());
            }
            document.open();

            Color primaryBlue = new Color(37, 99, 235);
            Color darkNeutral = new Color(15, 23, 42);
            Color lightGray = new Color(248, 250, 252);
            Color borderGray = new Color(226, 232, 240);
            Color accentGreen = new Color(22, 163, 74);
            Color accentRed = new Color(220, 38, 38);
            Color accentAmber = new Color(217, 119, 6);

            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18, primaryBlue);
            Font subtitleFont = FontFactory.getFont(FontFactory.HELVETICA, 9, Color.GRAY);
            Font demoTagFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, accentAmber);
            Font sectionTitleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, darkNeutral);
            Font boldFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, darkNeutral);
            Font normalFont = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, darkNeutral);
            Font pnrFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13, primaryBlue);
            Color statusColor = booking.getStatus() == BookingStatus.CANCELLED
                    ? accentRed
                    : (booking.getStatus() == BookingStatus.PENDING ? accentAmber : accentGreen);
            Font statusFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, statusColor);

            // Header Table: Brand + PNR + QR Verification Block
            float[] headerCols = booking.getVerificationToken() != null && !booking.getVerificationToken().isBlank()
                    ? new float[]{2.8f, 1.9f, 1.0f}
                    : new float[]{3.0f, 2.0f};
            PdfPTable headerTable = new PdfPTable(headerCols.length);
            headerTable.setWidthPercentage(100);
            headerTable.setWidths(headerCols);
            headerTable.setSpacingAfter(14);

            PdfPCell logoCell = new PdfPCell();
            logoCell.setBorder(Rectangle.NO_BORDER);
            logoCell.addElement(new Paragraph("RAILGO EXPRESS", titleFont));
            logoCell.addElement(new Paragraph("Electronic Reservation Slip (Demo / Not an Official Railway Ticket)", subtitleFont));
            logoCell.addElement(new Paragraph("DEMO SLIP • FOR SIMULATION & TESTING ONLY", demoTagFont));
            headerTable.addCell(logoCell);

            PdfPCell pnrCell = new PdfPCell();
            pnrCell.setBorder(Rectangle.BOX);
            pnrCell.setBorderColor(primaryBlue);
            pnrCell.setBackgroundColor(lightGray);
            pnrCell.setPadding(8);
            Paragraph pnrPara = new Paragraph("PNR: " + sanitizePdfText(booking.getPnr(), 20), pnrFont);
            pnrPara.setAlignment(Element.ALIGN_RIGHT);
            pnrCell.addElement(pnrPara);
            Paragraph statusPara = new Paragraph("STATUS: " + sanitizePdfText(String.valueOf(booking.getStatus()), 24), statusFont);
            statusPara.setAlignment(Element.ALIGN_RIGHT);
            pnrCell.addElement(statusPara);
            if (booking.getSupportReference() != null) {
                Paragraph supPara = new Paragraph("Ref: " + sanitizePdfText(booking.getSupportReference(), 32), subtitleFont);
                supPara.setAlignment(Element.ALIGN_RIGHT);
                pnrCell.addElement(supPara);
            }
            headerTable.addCell(pnrCell);

            if (headerCols.length == 3) {
                PdfPCell qrCell = new PdfPCell();
                qrCell.setBorder(Rectangle.BOX);
                qrCell.setBorderColor(borderGray);
                qrCell.setPadding(4);
                qrCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                qrCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                Image qrImage = buildOpaqueQrImage("RAILGO:VERIFY:" + sanitizePdfText(booking.getVerificationToken(), 64));
                if (qrImage != null) {
                    qrImage.scaleToFit(58, 58);
                    qrImage.setAlignment(Element.ALIGN_CENTER);
                    qrCell.addElement(qrImage);
                }
                Paragraph qrCaption = new Paragraph("QR Verify", FontFactory.getFont(FontFactory.HELVETICA, 7, Color.GRAY));
                qrCaption.setAlignment(Element.ALIGN_CENTER);
                qrCell.addElement(qrCaption);
                headerTable.addCell(qrCell);
            }

            document.add(headerTable);

            // Snapshot Journey Info Table
            String depDateStr = (booking.getBoardingDate() != null ? booking.getBoardingDate() : booking.getJourneyDate()).format(DATE_FORMATTER);
            String arrDateStr = (booking.getArrivalDate() != null ? booking.getArrivalDate() : booking.getJourneyDate()).format(DATE_FORMATTER);
            String bookDateStr = booking.getBookingDate() != null ? booking.getBookingDate().format(TIME_FORMATTER) : "-";

            PdfPTable journeyTable = new PdfPTable(4);
            journeyTable.setWidthPercentage(100);
            journeyTable.setSpacingAfter(14);
            journeyTable.setWidths(new float[]{2.2f, 1.8f, 2f, 2f});

            addKeyValCell(journeyTable, "Train Number & Name",
                    sanitizePdfText(booking.getTrainNumber(), 12) + " - " + sanitizePdfText(booking.getTrainName(), 60),
                    normalFont);
            addKeyValCell(journeyTable, "Class & Quota",
                    sanitizePdfText(booking.getClassCode(), 8) + " / " + sanitizePdfText(String.valueOf(booking.getQuotaCode() != null ? booking.getQuotaCode() : "GENERAL"), 16),
                    normalFont);
            addKeyValCell(journeyTable, "Booking Date", sanitizePdfText(bookDateStr, 32), normalFont);
            addKeyValCell(journeyTable, "Trip Category",
                    sanitizePdfText(booking.getTripCategory() != null ? booking.getTripCategory() : String.valueOf(booking.getStatus()), 20),
                    normalFont);

            addKeyValCell(journeyTable, "Boarding Station",
                    sanitizePdfText(booking.getFromStationName(), 50) + " (" + sanitizePdfText(booking.getFromStationCode(), 10) + ")",
                    normalFont);
            addKeyValCell(journeyTable, "Departure",
                    sanitizePdfText(booking.getDepartureTime(), 12) + " hrs (" + depDateStr + ")",
                    normalFont);
            addKeyValCell(journeyTable, "Destination Station",
                    sanitizePdfText(booking.getToStationName(), 50) + " (" + sanitizePdfText(booking.getToStationCode(), 10) + ")",
                    normalFont);
            addKeyValCell(journeyTable, "Arrival",
                    sanitizePdfText(booking.getArrivalTime(), 12) + " hrs (" + arrDateStr + ")",
                    normalFont);

            document.add(journeyTable);

            // Passengers Section
            Paragraph passHeading = new Paragraph("Passenger Allocation Details", sectionTitleFont);
            passHeading.setSpacingAfter(6);
            document.add(passHeading);

            PdfPTable passTable = new PdfPTable(7);
            passTable.setWidthPercentage(100);
            passTable.setSpacingAfter(14);
            passTable.setWidths(new float[]{0.8f, 3.2f, 1.1f, 1.4f, 1.6f, 2.2f, 1.8f});

            addTableHeader(passTable, "#", primaryBlue);
            addTableHeader(passTable, "Passenger Name", primaryBlue);
            addTableHeader(passTable, "Age", primaryBlue);
            addTableHeader(passTable, "Gender", primaryBlue);
            addTableHeader(passTable, "Coach", primaryBlue);
            addTableHeader(passTable, "Seat / Queue", primaryBlue);
            addTableHeader(passTable, "Status", primaryBlue);

            int idx = 1;
            if (booking.getPassengers() != null) {
                for (BookingDto.PassengerResponse p : booking.getPassengers()) {
                    addTableCell(passTable, String.valueOf(idx++), normalFont, borderGray);
                    addTableCell(passTable, sanitizePdfText(p.getName(), 80), boldFont, borderGray);
                    addTableCell(passTable, p.getAge() != null ? String.valueOf(p.getAge()) : "-", normalFont, borderGray);
                    addTableCell(passTable, sanitizePdfText(p.getGender(), 12), normalFont, borderGray);
                    addTableCell(passTable, p.getCoachNumber() != null ? sanitizePdfText(p.getCoachNumber(), 12) : "QUEUE", boldFont, borderGray);
                    String berthLabel = p.getSeatNumber() != null
                            ? p.getSeatNumber() + " (" + sanitizePdfText(p.getSeatType() != null ? p.getSeatType().name() : "Berth", 16) + ")"
                            : sanitizePdfText(p.getQueueLabel() != null ? p.getQueueLabel() : "QUEUE", 24);
                    addTableCell(passTable, berthLabel, boldFont, borderGray);
                    String allocStatus = p.getStatus() == BookingStatus.CANCELLED
                            ? "CANCELLED"
                            : (p.getReservationStatus() != null ? p.getReservationStatus().name() : String.valueOf(p.getStatus()));
                    addTableCell(passTable, sanitizePdfText(allocStatus, 20), boldFont, borderGray);
                }
            }
            document.add(passTable);

            // Payment & Fare Breakdown Section
            Paragraph fareHeading = new Paragraph("Payment & Refund Breakdown", sectionTitleFont);
            fareHeading.setSpacingAfter(6);
            document.add(fareHeading);

            PdfPTable fareTable = new PdfPTable(2);
            fareTable.setWidthPercentage(100);
            fareTable.setSpacingAfter(12);
            fareTable.setWidths(new float[]{3, 2});

            addFareRow(fareTable, "Ticket Base Fare", formatCurrency(booking.getBaseFare()), normalFont);
            addFareRow(fareTable, "Reservation Charges", formatCurrency(booking.getReservationFee()), normalFont);
            addFareRow(fareTable, "Goods & Services Tax (GST)", formatCurrency(booking.getGst()), normalFont);
            addFareRow(fareTable, "Total Fare Amount", formatCurrency(booking.getTotalAmount()), boldFont);

            if (booking.getPayment() != null) {
                addFareRow(fareTable, "Payment Status & Method",
                        sanitizePdfText(booking.getPayment().getStatus() + " • " + booking.getPayment().getPaymentMethod() + " (" + booking.getPayment().getTransactionId() + ")", 80),
                        normalFont);
            } else if (booking.getPaymentOrder() != null) {
                addFareRow(fareTable, "Payment Order Status",
                        sanitizePdfText(booking.getPaymentOrder().getStatus() + " (" + booking.getPaymentOrder().getOrderId() + ")", 80),
                        normalFont);
            }
            if (booking.getCancellationRefund() != null) {
                addFareRow(fareTable, "Total Refunded", formatCurrency(booking.getCancellationRefund()), boldFont);
            }
            document.add(fareTable);

            // Individual Refunds Table (if any)
            if (booking.getRefunds() != null && !booking.getRefunds().isEmpty()) {
                PdfPTable refundTable = new PdfPTable(4);
                refundTable.setWidthPercentage(100);
                refundTable.setSpacingAfter(14);
                refundTable.setWidths(new float[]{2.5f, 1.5f, 1.5f, 1.5f});
                addTableHeader(refundTable, "Refund Ref", darkNeutral);
                addTableHeader(refundTable, "Refund Amount", darkNeutral);
                addTableHeader(refundTable, "Deduction Fee", darkNeutral);
                addTableHeader(refundTable, "Status", darkNeutral);
                for (PaymentDto.RefundRecordResponse r : booking.getRefunds()) {
                    addTableCell(refundTable, sanitizePdfText(r.getRefundId(), 40), normalFont, borderGray);
                    addTableCell(refundTable, formatCurrency(r.getAmount()), boldFont, borderGray);
                    addTableCell(refundTable, formatCurrency(r.getFee()), normalFont, borderGray);
                    addTableCell(refundTable, sanitizePdfText(String.valueOf(r.getStatus()), 20), boldFont, borderGray);
                }
                document.add(refundTable);
            }

            // Instructions Footer (strictly Demo / Non-official)
            PdfPTable footerTable = new PdfPTable(1);
            footerTable.setWidthPercentage(100);
            PdfPCell footerCell = new PdfPCell();
            footerCell.setBackgroundColor(lightGray);
            footerCell.setBorderColor(borderGray);
            footerCell.setPadding(10);
            footerCell.addElement(new Paragraph("Important Passenger & Demo Notice:", boldFont));
            footerCell.addElement(new Paragraph("1. DEMO / NOT OFFICIAL: This reservation slip is generated by the RailGo application and is not an official government railway ticket.", subtitleFont));
            footerCell.addElement(new Paragraph("2. QR Privacy: The verification QR code embeds only an opaque non-PII verification token and contains no personal contact data.", subtitleFont));
            footerCell.addElement(new Paragraph("3. Support Reference: " + sanitizePdfText(booking.getSupportReference(), 32) + " • Cancellation and refunds follow server policy " + sanitizePdfText(booking.getFarePolicyVersion() != null ? booking.getFarePolicyVersion() : "2026.1", 16) + ".", subtitleFont));
            footerTable.addCell(footerCell);
            document.add(footerTable);

            document.close();
        } catch (Exception e) {
            throw new RuntimeException("Error generating ticket PDF", e);
        }

        return out.toByteArray();
    }

    private Image buildOpaqueQrImage(String payload) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(payload, BarcodeFormat.QR_CODE, 140, 140);
            int width = matrix.getWidth();
            int height = matrix.getHeight();
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0x0F172A : 0xFFFFFF);
                }
            }
            return Image.getInstance(image, null);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String sanitizePdfText(String input, int maxLen) {
        if (input == null) {
            return "-";
        }
        StringBuilder sb = new StringBuilder(Math.min(input.length(), maxLen));
        for (int i = 0; i < input.length() && sb.length() < maxLen; i++) {
            char c = input.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                sb.append(' ');
            } else if (c >= 32 && c != 127) {
                sb.append(c);
            }
        }
        String cleaned = sb.toString().trim();
        return cleaned.isEmpty() ? "-" : cleaned;
    }

    private String formatCurrency(Double amount) {
        double safe = amount != null ? amount : 0.0;
        return "INR " + String.format("%.2f", safe);
    }

    private void addKeyValCell(PdfPTable table, String label, String value, Font valFont) {
        PdfPCell cell = new PdfPCell();
        cell.setPadding(6);
        cell.setBorderColor(new Color(226, 232, 240));
        Paragraph pLabel = new Paragraph(sanitizePdfText(label.toUpperCase(), 32), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f, Color.GRAY));
        Paragraph pVal = new Paragraph(sanitizePdfText(value, 80), valFont);
        cell.addElement(pLabel);
        cell.addElement(pVal);
        table.addCell(cell);
    }

    private void addTableHeader(PdfPTable table, String text, Color bg) {
        PdfPCell cell = new PdfPCell(new Phrase(sanitizePdfText(text, 30), FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.WHITE)));
        cell.setBackgroundColor(bg);
        cell.setPadding(5);
        table.addCell(cell);
    }

    private void addTableCell(PdfPTable table, String text, Font font, Color border) {
        PdfPCell cell = new PdfPCell(new Phrase(sanitizePdfText(text, 80), font));
        cell.setPadding(5);
        cell.setBorderColor(border);
        table.addCell(cell);
    }

    private void addFareRow(PdfPTable table, String label, String value, Font font) {
        PdfPCell cell1 = new PdfPCell(new Phrase(sanitizePdfText(label, 50), font));
        cell1.setPadding(5);
        cell1.setBorderColor(new Color(226, 232, 240));

        PdfPCell cell2 = new PdfPCell(new Phrase(sanitizePdfText(value, 80), font));
        cell2.setPadding(5);
        cell2.setHorizontalAlignment(Element.ALIGN_RIGHT);
        cell2.setBorderColor(new Color(226, 232, 240));

        table.addCell(cell1);
        table.addCell(cell2);
    }

    private static class CancelledWatermarkEvent extends PdfPageEventHelper {
        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte canvas = writer.getDirectContent();
            PdfGState gs = new PdfGState();
            gs.setFillOpacity(0.16f);
            canvas.saveState();
            canvas.setGState(gs);
            Font watermarkFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 72, new Color(220, 38, 38));
            ColumnText.showTextAligned(
                    canvas,
                    Element.ALIGN_CENTER,
                    new Phrase("CANCELLED", watermarkFont),
                    (document.left() + document.right()) / 2f,
                    (document.top() + document.bottom()) / 2f,
                    38f
            );
            canvas.restoreState();
        }
    }
}
