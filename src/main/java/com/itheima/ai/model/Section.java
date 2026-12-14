package com.itheima.ai.model;

import java.util.ArrayList;
import java.util.List;

public class Section {
    private final int level;
    private final List<String> headingPath;
    private final String heading;
    private final Integer pageNumber;
    private final Integer paragraphIndex;
    private final StringBuilder body = new StringBuilder();

    public Section(int level, List<String> headingPath, String heading,
                   Integer pageNumber, Integer paragraphIndex) {
        this.level = Math.max(1, level);
        this.headingPath = new ArrayList<>(headingPath == null ? List.of() : headingPath);
        this.heading = heading == null ? "" : heading;
        this.pageNumber = pageNumber;
        this.paragraphIndex = paragraphIndex;
    }
    public int level() { return level; }
    public List<String> headingPath() { return List.copyOf(headingPath); }
    public String heading() { return heading; }
    public Integer pageNumber() { return pageNumber; }
    public Integer paragraphIndex() { return paragraphIndex; }
    public String body() { return body.toString().trim(); }
    public void appendBody(String text) {
        if (text != null && !text.isBlank()) {
            if (!body.isEmpty()) body.append('\n');
            body.append(text.trim());
        }
    }
}