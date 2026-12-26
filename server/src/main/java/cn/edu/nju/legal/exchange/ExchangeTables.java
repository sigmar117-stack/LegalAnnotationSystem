package cn.edu.nju.legal.exchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static cn.edu.nju.legal.exchange.ExchangeData.*;

/** Data tables shared by CSV and the three-sheet Excel workbook. */
final class ExchangeTables {
    record Table(String name, List<List<String>> rows) { }

    static List<Table> tables(ExchangeFile file) {
        List<List<String>> documents = new ArrayList<>();
        documents.add(List.of("final_id","document_id","revision_id","guideline_version","title","reason_start","reason_end",
                "finalized_by","finalized_at","text_chunk_index","text_chunk"));
        int chunk = 1;
        for (String text : chunks(file.text())) {
            documents.add(row(file.finalId(),file.documentId(),file.revisionId(),file.guidelineVersion(),file.title(),
                    file.reasonRange().start(),file.reasonRange().end(),file.finalizedBy(),file.finalizedAt(),chunk++,text));
        }
        List<List<String>> elements = new ArrayList<>();
        elements.add(List.of("final_id","id","seq","start","end","level1","code","sub","text_chunk_index","text"));
        for (Proposition p : file.propositions()) {
            int index = 1;
            for (String text : chunks(p.text()))
                elements.add(row(file.finalId(),p.id(),p.seq(),p.start(),p.end(),p.level1(),p.code(),p.sub(),index++,text));
        }
        List<List<String>> relations = new ArrayList<>();
        relations.add(List.of("final_id","relation_id","kind","argument_index","op","target_id"));
        for (var relation : file.relations())
            for (int i = 0; i < relation.args().size(); i++) {
                var arg = relation.args().get(i);
                relations.add(row(file.finalId(),relation.relationId(),relation.kind(),i,arg.op(),arg.id()));
            }
        return List.of(new Table("documents",documents), new Table("elements",elements), new Table("relation-members",relations));
    }

    private static List<String> row(Object... values) {
        return Arrays.stream(values).map(v -> v == null ? "" : v.toString()).toList();
    }

    private static List<String> chunks(String value) {
        List<String> chunks = new ArrayList<>();
        for (int start = 0; start < value.length();) {
            int end = Math.min(value.length(), start + 32000);
            if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
            chunks.add(value.substring(start,end));
            start = end;
        }
        return chunks.isEmpty() ? List.of("") : chunks;
    }

    static byte[] csv(Table table) {
        StringBuilder text = new StringBuilder("\uFEFF");
        for (List<String> row : table.rows()) {
            for (int col = 0; col < row.size(); col++) {
                if (col > 0) text.append(',');
                String value = row.get(col);
                String trimmed = value.stripLeading();
                if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) value = "'" + value;
                text.append('"').append(value.replace("\"", "\"\"")).append('"');
            }
            text.append("\r\n");
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    static byte[] xlsx(List<Table> tables) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            StringBuilder content = new StringBuilder("""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    """);
            StringBuilder workbook = new StringBuilder("""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>
                    """);
            StringBuilder relationships = new StringBuilder("""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    """);
            for (int i = 0; i < tables.size(); i++) {
                int sheet = i + 1;
                content.append("<Override PartName=\"/xl/worksheets/sheet").append(sheet)
                        .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                workbook.append("<sheet name=\"").append(xml(tables.get(i).name())).append("\" sheetId=\"")
                        .append(sheet).append("\" r:id=\"rId").append(sheet).append("\"/>");
                relationships.append("<Relationship Id=\"rId").append(sheet)
                        .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                        .append(sheet).append(".xml\"/>");
                // Avoid inflation-ratio rejection for highly repetitive legal text in spreadsheet readers.
                // The outer export ZIP still compresses these worksheet bytes.
                zip.setLevel(Deflater.NO_COMPRESSION);
                put(zip, "xl/worksheets/sheet" + sheet + ".xml", worksheet(tables.get(i)));
                zip.setLevel(Deflater.DEFAULT_COMPRESSION);
            }
            put(zip,"[Content_Types].xml",content.append("</Types>").toString());
            put(zip,"xl/workbook.xml",workbook.append("</sheets></workbook>").toString());
            put(zip,"xl/_rels/workbook.xml.rels",relationships.append("</Relationships>").toString());
            put(zip,"_rels/.rels","""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
        }
        return output.toByteArray();
    }

    private static String worksheet(Table table) {
        StringBuilder xml = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                """);
        for (int i = 0; i < table.rows().size(); i++) {
            int row = i + 1;
            xml.append("<row r=\"").append(row).append("\">");
            List<String> values = table.rows().get(i);
            for (int j = 0; j < values.size(); j++) {
                xml.append("<c r=\"").append((char)('A' + j)).append(row).append('"');
                if (i > 0 && NUMERIC_COLUMNS.contains(table.rows().get(0).get(j)) && !values.get(j).isEmpty())
                    xml.append(" t=\"n\"><v>").append(values.get(j)).append("</v></c>");
                else
                    xml.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(values.get(j))).append("</t></is></c>");
            }
            xml.append("</row>");
        }
        return xml.append("</sheetData></worksheet>").toString();
    }

    private static final Set<String> NUMERIC_COLUMNS = Set.of("seq","start","end","reason_start","reason_end","text_chunk_index","argument_index");

    private static String xml(String text) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&') result.append("&amp;");
            else if (c == '<') result.append("&lt;");
            else if (c == '>') result.append("&gt;");
            else if (c == '"') result.append("&quot;");
            else if (c == '\r') result.append("&#13;");
            else if (c < 32 && c != '\n' && c != '\t' || c == 0xFFFE || c == 0xFFFF)
                result.append(String.format("_x%04X_", (int)c));
            else if (c == '_' && i + 6 < text.length() && text.substring(i, i + 7).matches("_x[0-9a-fA-F]{4}_"))
                result.append("_x005F_");
            else result.append(c);
        }
        return result.toString();
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        put(zip,name,text.getBytes(StandardCharsets.UTF_8));
    }
    static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }
}
