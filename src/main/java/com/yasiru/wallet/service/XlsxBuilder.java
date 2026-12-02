package com.yasiru.wallet.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Minimal .xlsx writer (no dependencies): several sheets, text/number cells, a few styles. */
final class XlsxBuilder {
    static final int NORMAL = 0, BOLD = 1, HEADER = 2, MONEY = 3, MONEY_BOLD = 4, TITLE = 5;

    record Cell(Object value, int style) {}

    static Cell text(String s) { return new Cell(s, NORMAL); }
    static Cell bold(String s) { return new Cell(s, BOLD); }
    static Cell header(String s) { return new Cell(s, HEADER); }
    static Cell title(String s) { return new Cell(s, TITLE); }
    static Cell money(BigDecimal v) { return new Cell(Money.scale(v), MONEY); }
    static Cell moneyBold(BigDecimal v) { return new Cell(Money.scale(v), MONEY_BOLD); }

    static final class Sheet {
        final String name;
        final double[] widths;
        final List<List<Cell>> rows = new ArrayList<>();

        Sheet(String name, double... widths) {
            this.name = name;
            this.widths = widths;
        }

        Sheet row(Cell... cells) {
            rows.add(Arrays.asList(cells));
            return this;
        }

        Sheet blank() {
            rows.add(List.of());
            return this;
        }
    }

    private static final String NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    static byte[] build(List<Sheet> sheets) throws IOException {
        if (sheets.isEmpty()) throw new IllegalArgumentException("no sheets");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            StringBuilder types = new StringBuilder(HEAD)
                    .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                    .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                    .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                    .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
                    .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
            StringBuilder wb = new StringBuilder(HEAD).append("<workbook xmlns=\"").append(NS).append("\" xmlns:r=\"").append(REL).append("\"><sheets>");
            StringBuilder rels = new StringBuilder(HEAD).append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            Set<String> used = new HashSet<>();
            for (int i = 0; i < sheets.size(); i++) {
                int n = i + 1;
                String name = uniqueName(sheets.get(i).name, used);
                types.append("<Override PartName=\"/xl/worksheets/sheet").append(n).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                wb.append("<sheet name=\"").append(esc(name)).append("\" sheetId=\"").append(n).append("\" r:id=\"rId").append(n).append("\"/>");
                rels.append("<Relationship Id=\"rId").append(n).append("\" Type=\"").append(REL).append("/worksheet\" Target=\"worksheets/sheet").append(n).append(".xml\"/>");
                put(zip, "xl/worksheets/sheet" + n + ".xml", sheetXml(sheets.get(i)));
            }
            rels.append("<Relationship Id=\"rId").append(sheets.size() + 1).append("\" Type=\"").append(REL).append("/styles\" Target=\"styles.xml\"/></Relationships>");
            put(zip, "[Content_Types].xml", types.append("</Types>").toString());
            put(zip, "_rels/.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"" + REL + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            put(zip, "xl/workbook.xml", wb.append("</sheets></workbook>").toString());
            put(zip, "xl/_rels/workbook.xml.rels", rels.toString());
            put(zip, "xl/styles.xml", STYLES);
        }
        return bytes.toByteArray();
    }

    private static String sheetXml(Sheet s) {
        StringBuilder x = new StringBuilder(HEAD).append("<worksheet xmlns=\"").append(NS).append("\">");
        if (s.widths.length > 0) {
            x.append("<cols>");
            for (int i = 0; i < s.widths.length; i++) {
                x.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(s.widths[i]).append("\" customWidth=\"1\"/>");
            }
            x.append("</cols>");
        }
        x.append("<sheetData>");
        for (int r = 0; r < s.rows.size(); r++) {
            List<Cell> row = s.rows.get(r);
            if (row.isEmpty()) continue;
            x.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < row.size(); c++) {
                Cell cell = row.get(c);
                if (cell == null || cell.value() == null) continue;
                String ref = col(c) + (r + 1);
                if (cell.value() instanceof Number n) {
                    String num = n instanceof BigDecimal bd ? bd.toPlainString() : n.toString();
                    x.append("<c r=\"").append(ref).append("\" s=\"").append(cell.style()).append("\"><v>").append(num).append("</v></c>");
                } else {
                    x.append("<c r=\"").append(ref).append("\" s=\"").append(cell.style()).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                            .append(esc(cell.value().toString())).append("</t></is></c>");
                }
            }
            x.append("</row>");
        }
        return x.append("</sheetData></worksheet>").toString();
    }

    private static String col(int i) {
        StringBuilder s = new StringBuilder();
        for (int n = i + 1; n > 0; n = (n - 1) / 26) s.insert(0, (char) ('A' + (n - 1) % 26));
        return s.toString();
    }

    /** Excel tab names: max 31 chars, none of []:*?/\ , unique. */
    private static String uniqueName(String raw, Set<String> used) {
        String base = raw.replaceAll("[\\[\\]:*?/\\\\]", " ").trim();
        if (base.isEmpty()) base = "Sheet";
        if (base.length() > 31) base = base.substring(0, 31);
        String name = base;
        for (int i = 2; !used.add(name.toLowerCase()); i++) {
            String suffix = " (" + i + ")";
            name = base.substring(0, Math.min(base.length(), 31 - suffix.length())) + suffix;
        }
        return name;
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                default -> {
                    if (ch >= 0x20 || ch == '\n' || ch == '\t') b.append(ch); // drop control chars XML forbids
                }
            }
        }
        return b.toString();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static final String STYLES = HEAD + "<styleSheet xmlns=\"" + NS + "\">"
            + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"#,##0.00\"/></numFmts>"
            + "<fonts count=\"3\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
            + "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>"
            + "<font><b/><sz val=\"14\"/><name val=\"Calibri\"/></font></fonts>"
            + "<fills count=\"4\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFB6D7A8\"/><bgColor indexed=\"64\"/></patternFill></fill>"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFFD966\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
            + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
            + "<cellXfs count=\"6\">"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>"
            + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
            + "<xf numFmtId=\"164\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\"/>"
            + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"3\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>"
            + "</cellXfs>"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>";
}
