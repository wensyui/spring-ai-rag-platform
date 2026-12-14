package com.itheima.ai.parser;

import com.itheima.ai.model.ParsedDocument;
import java.io.IOException;
import java.io.InputStream;

public interface DocumentParser {
    boolean supports(String fileName);
    ParsedDocument parse(InputStream input, String fileName) throws IOException;
}