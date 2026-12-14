package com.itheima.ai.parser;

import com.itheima.ai.model.ParsedDocument;
import com.itheima.ai.model.Section;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class HeadingAwareSplitter {
    private static final int MAX_CHARS = 2600;
    private static final int OVERLAP_CHARS = 240;

    public List<Document> split(ParsedDocument parsed) {
        List<Document> out = new ArrayList<>();
        int globalIndex = 0;
        for (Section section : parsed.sections()) {
            String body = section.body();
            if (body.isBlank()) continue;
            String headingPath = String.join(" > ", section.headingPath());
            String full = headingPath.isBlank() ? body : "[" + headingPath + "]\n" + body;
            List<String> chunks = splitText(full);
            for (int local = 0; local < chunks.size(); local++) {
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("file_name", parsed.fileName());
                metadata.put("source_type", parsed.sourceType());
                metadata.put("heading_path", headingPath);
                metadata.put("heading_level", section.level());
                metadata.put("heading_source", parsed.headingSource());
                metadata.put("chunk_index", globalIndex++);
                if (section.pageNumber() != null) metadata.put("page_number", section.pageNumber());
                if (section.paragraphIndex() != null) metadata.put("paragraph_index", section.paragraphIndex());
                out.add(new Document(UUID.randomUUID().toString(), chunks.get(local), metadata));
            }
        }
        return out;
    }

    private List<String> splitText(String text) {
        if (text.length() <= MAX_CHARS) return List.of(text);
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + MAX_CHARS);
            if (end < text.length()) {
                int boundary = text.lastIndexOf('\n', end);
                if (boundary > start + MAX_CHARS / 2) end = boundary;
            }
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) out.add(chunk);
            if (end >= text.length()) break;
            start = Math.max(start + 1, end - OVERLAP_CHARS);
        }
        return out;
    }
}