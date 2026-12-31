package cn.edu.nju.legal.document;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtractionTest {
    @Test void textAndOffsets() {
        var text="南京市鼓楼区人民法院\r\n（2026）苏01民初100号\n𠀀本院认为，甲应还款。判决如下：";
        var p=Extraction.preview(Extraction.read(file("a.txt",text.getBytes(StandardCharsets.UTF_8))));
        assertEquals("本院认为，甲应还款。",text.substring(p.reasonStart(),p.reasonEnd()));
        assertEquals("（2026）苏01民初100号",p.meta().get("caseNumber"));
    }
    @Test void legacyChineseText() throws Exception {
        var text="本院认为，甲应还款。";
        assertEquals(text,Extraction.read(file("中文.txt",text.getBytes("GBK"))));
        var error=assertThrows(cn.edu.nju.legal.common.ApiException.class,
            () -> Extraction.read(file("残缺.txt",new byte[]{(byte)0x81})));
        assertTrue(error.getMessage().contains("残缺.txt"));
    }
    @Test void word() throws Exception {
        try (var doc=new XWPFDocument(); var out=new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("本院认为");
            doc.write(out);
            assertTrue(Extraction.read(file("a.docx",out.toByteArray())).contains("本院认为"));
        }
    }
    @Test void pdf() throws Exception {
        try (var doc=new PDDocument(); var out=new ByteArrayOutputStream()) {
            PDPage page=new PDPage();
            doc.addPage(page);
            try (var stream=new PDPageContentStream(doc,page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                stream.showText("Decision 234");
                stream.endText();
            }
            doc.save(out);
            assertTrue(Extraction.read(file("a.pdf",out.toByteArray())).contains("Decision 234"));
        }
    }
    private MockMultipartFile file(String name,byte[] data) {
        return new MockMultipartFile("file",name,"application/octet-stream",data);
    }
}
