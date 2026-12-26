package cn.edu.nju.legal.exchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipOutputStream;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import static cn.edu.nju.legal.exchange.ExchangeHashes.sha256;

final class ExchangeArchive {
    record Generated(Manifest manifest, byte[] bytes) { }
    private final ExchangeJson json;

    ExchangeArchive(ExchangeJson json) { this.json = json; }

    Generated generate(ExportRecord record) throws IOException {
        List<ManifestItem> items = new ArrayList<>();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (FrozenItem item : record.frozenItems()) {
                ExchangeFile file = item.file();
                String stem = stem(file.finalId());
                byte[] jsonBytes = json.encode(file);
                byte[] graphBytes = json.encode(item.graphInput());
                String graphHash = sha256(graphBytes);
                List<FileEntry> files = new ArrayList<>();
                List<WebFile> webFiles = new ArrayList<>();
                List<ExchangeTables.Table> tables = ExchangeTables.tables(file);
                for (Format format : record.formats()) {
                    switch (format) {
                        case JSON -> add(zip, files, stem + ".json", format, jsonBytes);
                        case CSV -> {
                            for (var table : tables) add(zip, files, stem + "-" + table.name() + ".csv", format, ExchangeTables.csv(table));
                        }
                        case XLSX -> add(zip, files, stem + ".xlsx", format, ExchangeTables.xlsx(tables));
                        case SVG, PNG, JPG -> webFiles.add(new WebFile(stem + "." + format.name().toLowerCase(Locale.ROOT), format, graphHash));
                    }
                }
                if (!webFiles.isEmpty()) add(zip, files, stem + "-graph-input.json", Format.JSON, graphBytes);
                items.add(new ManifestItem(file.finalId(), file.documentId(), file.revisionId(), file.guidelineVersion(),
                        sha256(jsonBytes), item.graphInput(), graphHash, files, webFiles));
            }
            Manifest manifest = new Manifest(record.id(), record.createdAt(), record.formats(), items);
            ExchangeTables.put(zip, "manifest.json", json.encode(manifest));
            zip.finish();
            return new Generated(manifest, output.toByteArray());
        }
    }

    private static void add(ZipOutputStream zip, List<FileEntry> files, String name, Format format, byte[] bytes) throws IOException {
        ExchangeTables.put(zip,name,bytes);
        files.add(new FileEntry(name,format,sha256(bytes),bytes.length));
    }

    static String stem(String id) {
        return "final-" + (id.matches("[A-Za-z0-9_-]{1,80}") ? id : sha256(id.getBytes(StandardCharsets.UTF_8)));
    }
}
