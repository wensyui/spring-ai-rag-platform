package com.itheima.ai.parser;

import com.itheima.ai.model.ParsedDocument;
import com.itheima.ai.model.Section;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;

@Component
public class PdfDocumentParser implements DocumentParser {
    private static final Pattern NUMBERED = Pattern.compile(
        "^(第[一二三四五六七八九十百0-9]+[章节篇部分]|\\d+(?:\\.\\d+){0,4}[、.．]?\\s+).{1,100}$");

    @Override public boolean supports(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    @Override public ParsedDocument parse(InputStream input, String fileName) throws IOException {
        byte[] bytes = input.readAllBytes();
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            Map<Integer, List<String>> bookmarks = readBookmarks(pdf);
            List<Section> sections = new ArrayList<>();
            Deque<String> path = new ArrayDeque<>();
            String headingSource = bookmarks.isEmpty() ? "heuristic" : "bookmark";
            int pageCount = pdf.getNumberOfPages();

            for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
                int pageNo = pageIndex + 1;
                List<String> pageHeadings = bookmarks.getOrDefault(pageNo, List.of());
                for (String title : pageHeadings) {
                    path.clear();
                    path.addAll(List.of(title.split("\\s*>\\s*")));
                    sections.add(new Section(path.size(), new ArrayList<>(path),
                            title.substring(title.lastIndexOf('>') + 1).trim(), pageNo, null));
                }
            }

            PDFTextStripper stripper = new PDFTextStripper();
            for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
                int pageNo = pageIndex + 1;
                stripper.setStartPage(pageNo);
                stripper.setEndPage(pageNo);
                String pageText = stripper.getText(pdf);
                if (pageText == null || pageText.isBlank()) continue;

                Section target = latestSectionAtOrBefore(sections, pageNo);
                if (target == null) {
                    List<String> lines = Arrays.stream(pageText.split("\\R"))
                        .map(String::trim).filter(s -> !s.isEmpty()).toList();
                    StringBuilder body = new StringBuilder();
                    for (String line : lines) {
                        if (looksLikeHeading(line) && body.length() > 0) {
                            Section s = new Section(1, List.of(line), line, pageNo, null);
                            sections.add(s);
                            target = s;
                            body.setLength(0);
                        } else if (looksLikeHeading(line) && body.length() == 0) {
                            target = new Section(1, List.of(line), line, pageNo, null);
                            sections.add(target);
                        } else {
                            if (body.length() > 0) body.append('\n');
                            body.append(line);
                        }
                    }
                    if (body.length() > 0) {
                        if (target == null) {
                            target = new Section(1, List.of("Page " + pageNo),
                                    "Page " + pageNo, pageNo, null);
                            sections.add(target);
                        }
                        target.appendBody(body.toString());
                    }
                } else {
                    target.appendBody(pageText);
                }
            }
            if (sections.stream().noneMatch(s -> !s.body().isBlank())) {
                sections = fallbackPageSections(pdf);
                headingSource = "none";
            }
            return new ParsedDocument(fileName, "pdf", headingSource, sections);
        }
    }

    private Map<Integer, List<String>> readBookmarks(PDDocument pdf) throws IOException {
        Map<Integer, List<String>> map = new TreeMap<>();
        PDDocumentOutline outline = pdf.getDocumentCatalog().getDocumentOutline();
        if (outline == null) return map;
        walk(outline.getFirstChild(), new ArrayDeque<>(), map, pdf);
        return map;
    }

    private void walk(PDOutlineItem item, Deque<String> parent,
                      Map<Integer, List<String>> map, PDDocument pdf) throws IOException {
        for (PDOutlineItem current = item; current != null; current = current.getNextSibling()) {
            Deque<String> path = new ArrayDeque<>(parent);
            path.addLast(current.getTitle() == null ? "Untitled section" : current.getTitle());
            int page = destinationPage(current, pdf);
            if (page > 0) map.computeIfAbsent(page, k -> new ArrayList<>())
                    .add(String.join(" > ", path));
            walk(current.getFirstChild(), path, map, pdf);
        }
    }

    private int destinationPage(PDOutlineItem item, PDDocument pdf) throws IOException {
        if (item.getDestination() instanceof PDPageDestination dest) {
            PDPage page = dest.getPage();
            if (page != null) return pdf.getPages().indexOf(page) + 1;
        }
        try {
            var action = item.getAction();
            if (action instanceof org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo goTo
                    && goTo.getDestination() instanceof PDPageDestination dest) {
                PDPage page = dest.getPage();
                if (page != null) return pdf.getPages().indexOf(page) + 1;
            }
        } catch (Exception ignored) { }
        return -1;
    }

    private Section latestSectionAtOrBefore(List<Section> sections, int page) {
        Section best = null;
        for (Section s : sections) {
            if (s.pageNumber() != null && s.pageNumber() <= page
                    && (best == null || s.pageNumber() >= best.pageNumber())) best = s;
        }
        return best;
    }

    private boolean looksLikeHeading(String line) {
        return line.length() <= 120 && (NUMBERED.matcher(line).matches()
                || line.matches("^[一二三四五六七八九十]+、.{2,60}$"));
    }

    private List<Section> fallbackPageSections(PDDocument pdf) throws IOException {
        List<Section> result = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper();
        for (int p = 1; p <= pdf.getNumberOfPages(); p++) {
            stripper.setStartPage(p); stripper.setEndPage(p);
            String text = stripper.getText(pdf).trim();
            if (!text.isEmpty()) {
                Section s = new Section(1, List.of("Page " + p), "Page " + p, p, null);
                s.appendBody(text); result.add(s);
            }
        }
        return result;
    }
}