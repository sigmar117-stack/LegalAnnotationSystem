package cn.edu.nju.legal.document;

import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.Ids;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;
import java.nio.charset.CharacterCodingException;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class Extraction {
    private Extraction() {}
    public record Preview(String previewId,String title,String text,int reasonStart,int reasonEnd,Map<String,String> meta) {}
    private static final Pattern START = Pattern.compile("本院认为|裁判理由|法院认为|本院经审查认为");
    private static final Pattern END = Pattern.compile("判决如下|裁定如下|审判长|审判员|书记员|关联索引");
    private static final Pattern NUMBER = Pattern.compile("[（(]\\d{4}[）)][^\\r\\n，。；]{1,48}号");

    public static Preview preview(String text) {
        if (text == null || text.isBlank()) throw ApiException.invalid("未提取到文字，请使用文本型文书或粘贴全文");
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        var start = START.matcher(text);
        int from = start.find() ? start.start() : 0;
        var end = END.matcher(text);
        int to = end.find(from) && end.start()>from ? end.start() : text.length();
        var number = NUMBER.matcher(text);
        String title = text.lines().map(String::trim).filter(s -> !s.isBlank()).findFirst().orElse("");
        if (title.length()>100) title = "";
        String court = text.lines().map(String::trim).filter(s -> s.endsWith("法院") && s.length()<100).findFirst().orElse("");
        return new Preview(Ids.sha256Hex(text),title,text,from,to,Map.of("court",court,"caseNumber",number.find()?number.group():""));
    }

    public static String read(MultipartFile file) {
        String name = String.valueOf(file.getOriginalFilename()).toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".txt")) {
                ByteBuffer bytes = ByteBuffer.wrap(file.getBytes());
                try {
                    return StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
                } catch (CharacterCodingException ex) {
                    return Charset.forName("GBK").newDecoder().decode(bytes.rewind()).toString();
                }
            }
            if (name.endsWith(".docx")) {
                try (var input=file.getInputStream(); var doc=new XWPFDocument(input); var extractor=new XWPFWordExtractor(doc)) {
                    return extractor.getText();
                }
            }
            if (name.endsWith(".pdf")) {
                try (var pdf=Loader.loadPDF(file.getBytes())) { return new PDFTextStripper().getText(pdf); }
            }
        } catch (IOException | org.apache.poi.ooxml.POIXMLException | org.apache.poi.UnsupportedFileFormatException e) {
            throw ApiException.invalid("无法解析文件「" + file.getOriginalFilename() + "」，请检查文件内容、加密状态和文本编码");
        }
        throw ApiException.invalid("支持 UTF-8 或 GBK 编码的 TXT、DOCX 或文本型 PDF");
    }
}
