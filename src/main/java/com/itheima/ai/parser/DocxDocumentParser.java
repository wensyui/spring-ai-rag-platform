package com.itheima.ai.parser;

import com.itheima.ai.model.ParsedDocument;
import com.itheima.ai.model.Section;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class DocxDocumentParser implements DocumentParser {
    private static final Pattern HEADING_NAME = Pattern.compile("(?i).*heading\\s*([1-9]).*");
    
    @Override public boolean supports(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".docx");
    }

    @Override public ParsedDocument parse(InputStream input, String fileName) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(input)) {
            List<Section> sections = new ArrayList<>();
            Deque<String> path = new ArrayDeque<>();
            int paragraphIndex = 0;
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph para) {
                    paragraphIndex++;
                    String text = para.getText().trim();
                    if (text.isEmpty()) continue;
                    Integer level = headingLevel(para, doc);
                    if (level != null) {
                        while (path.size() >= level) path.removeLast();
                        while (path.size() < level - 1) path.addLast("Untitled");
                        path.addLast(text);
                        sections.add(new Section(level, new ArrayList<>(path), text, null, paragraphIndex));
                    } else {
                        ensureSection(sections, path, paragraphIndex).appendBody(text);
                    }
                } else if (element instanceof XWPFTable table) {
                    paragraphIndex++;
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String cellText = cell.getText().replaceAll("\\s+", " ").trim();
                            if (!cellText.isEmpty()) cells.add(cellText);
                        }
                        if (!cells.isEmpty()) ensureSection(sections, path, paragraphIndex)
                                .appendBody(String.join(" | ", cells));
                    }
                }
            }
            return new ParsedDocument(fileName, "docx", "style", sections);
        }
    }

    private Section ensureSection(List<Section> sections, Deque<String> path, int para) {
        if (!sections.isEmpty()) return sections.get(sections.size() - 1);
        List<String> fallback = path.isEmpty() ? List.of("Document body") : new ArrayList<>(path);
        Section section = new Section(Math.max(1, fallback.size()), fallback,
                fallback.get(fallback.size() - 1), null, para);
        sections.add(section);
        return section;
    }

    private Integer headingLevel(XWPFParagraph para, XWPFDocument doc) {
        String styleId = para.getStyle();
        if (styleId != null) {
            Matcher m = HEADING_NAME.matcher(styleId);
            if (m.matches()) return Integer.parseInt(m.group(1));
            XWPFStyles styles = doc.getStyles();
            Set<String> seen = new HashSet<>();
            String current = styleId;
            while (styles != null && current != null && seen.add(current)) {
                XWPFStyle style = styles.getStyle(current);
                if (style == null) break;
                String name = style.getName();
                if (name != null && (m = HEADING_NAME.matcher(name)).matches())
                    return Integer.parseInt(m.group(1));
                CTStyle ct = style.getCTStyle();
                current = ct.isSetBasedOn() ? ct.getBasedOn().getVal() : null;
            }
        }
        try {
            CTPPr pPr = para.getCTP().getPPr();
            if (pPr != null && pPr.isSetOutlineLvl()) return pPr.getOutlineLvl().getVal().intValue() + 1;
        } catch (Exception ignored) { }
        return null;
    }
}