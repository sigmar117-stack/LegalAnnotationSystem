package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.FormalWorkspace.*;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipInputStream;
import static cn.edu.nju.legal.exchange.ExchangeData.*;

/** Reproducible long-text and multi-final archive smoke test with an independent Excel reader. */
public final class FormalArchiveCapacityCheck {
    public static void main(String[] args) throws Exception {
        String source = "甲".repeat(31999) + "𠀀" + "乙".repeat(68000) + "。";
        int codePoints = source.codePointCount(0,source.length());
        Instant now = Instant.parse("2026-10-20T02:00:00Z");
        List<FrozenItem> items = new ArrayList<>();
        for (int i=1;i<=12;i++) {
            String finalId="F"+i, revision="D"+i;
            var element=new Element("e1",1,0,source.length(),"SF",null);
            var snapshot=new Snapshot("I"+i,revision,"v1.2",List.of(element),List.of());
            var file=new ExchangeFile("1.0","doc"+i,revision,"v1.2","Synthetic "+i,source,
                    new Span(0,codePoints),List.of(new Proposition("e1",1,0,codePoints,source,"SF","SF",null)),
                    List.of(),List.of(),finalId,1L,1L,List.of(),List.of(),List.of(),"C",now);
            items.add(new FrozenItem(file,new GraphInput(finalId,revision,"v1.2",snapshot,
                    new Document(revision,source,new Range(0,source.length())),Map.of(),Map.of())));
        }
        var record=new ExportRecord("capacity","G","M","capacity","synthetic",now,now,Status.GENERATING,
                List.of(Format.JSON,Format.CSV,Format.XLSX,Format.SVG,Format.PNG,Format.JPG),items,null,null,null);
        long started=System.nanoTime();
        var archive=new ExchangeArchive(new JacksonExchangeJson()).generate(record);
        double generationSeconds=(System.nanoTime()-started)/1e9;
        Map<String,byte[]> files=new HashMap<>();
        try(var zip=new ZipInputStream(new ByteArrayInputStream(archive.bytes()))) {
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) files.put(entry.getName(),zip.readAllBytes());
        }
        if (archive.manifest().items().size()!=12 || files.size()!=73) throw new AssertionError("Incomplete archive");
        for(var item:archive.manifest().items()) {
            for(var entry:item.files()) {
                byte[] bytes=files.get(entry.name());
                if(bytes==null || bytes.length!=entry.bytes() || !ExchangeHashes.sha256(bytes).equals(entry.sha256())) {
                    throw new AssertionError("Manifest mismatch: "+entry.name());
                }
            }
            var decoded=new JacksonExchangeJson().decode(files.get("final-"+item.finalId()+".json"));
            if(!source.equals(decoded.text()) || decoded.propositions().get(0).end()!=codePoints) {
                throw new AssertionError("Unicode or JSON mismatch");
            }
            try(var workbook=WorkbookFactory.create(new ByteArrayInputStream(files.get("final-"+item.finalId()+".xlsx")))) {
                for(int sheetIndex=0;sheetIndex<2;sheetIndex++) {
                    var sheet=workbook.getSheetAt(sheetIndex);
                    int column=sheetIndex==0?10:9;
                    StringBuilder joined=new StringBuilder();
                    for(int row=1;row<=sheet.getLastRowNum();row++) {
                        String cell=sheet.getRow(row).getCell(column).getStringCellValue();
                        if(cell.length()>32000 || Character.isHighSurrogate(cell.charAt(cell.length()-1))) {
                            throw new AssertionError("Invalid Excel cell chunk");
                        }
                        joined.append(cell);
                    }
                    if(!source.contentEquals(joined)) throw new AssertionError("Excel long text reconstruction mismatch");
                }
            }
        }
        System.out.printf(Locale.ROOT,"PASS: %d documents x %d code points; %d ZIP entries, %d bytes, generated in %.2f s; all checksums and POI long-text round trips verified%n",
                items.size(),codePoints,files.size(),archive.bytes().length,generationSeconds);
    }
}
