package com.itheima.ai.model;

import java.util.List;

public record ParsedDocument(String fileName, String sourceType,
                             String headingSource, List<Section> sections) {
    public ParsedDocument {
        sections = List.copyOf(sections == null ? List.of() : sections);
    }
}