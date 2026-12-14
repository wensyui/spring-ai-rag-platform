package com.itheima.ai.index;

import jakarta.annotation.PreDestroy;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.*;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Bm25Index implements AutoCloseable {
    private final Directory directory = new ByteBuffersDirectory();
    private final Analyzer analyzer = new SmartChineseAnalyzer();
    private final IndexWriter writer;
    private final Map<String, Document> cache = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> idsByFile = new ConcurrentHashMap<>();

    public Bm25Index() throws IOException {
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setSimilarity(new BM25Similarity());
        writer = new IndexWriter(directory, config);
    }

    public synchronized void replaceFile(String fileName, List<Document> docs) throws IOException {
        deleteFile(fileName);
        for (Document doc : docs) {
            org.apache.lucene.document.Document ld = new org.apache.lucene.document.Document();
            ld.add(new StringField("id", doc.getId(), Field.Store.YES));
            ld.add(new TextField("text", doc.getText(), Field.Store.NO));
            ld.add(new StringField("file_name", fileName, Field.Store.YES));
            Object heading = doc.getMetadata().get("heading_path");
            if (heading != null) ld.add(new TextField("heading_path", heading.toString(), Field.Store.NO));
            writer.addDocument(ld);
            cache.put(doc.getId(), doc);
            idsByFile.computeIfAbsent(fileName, k -> ConcurrentHashMap.newKeySet()).add(doc.getId());
        }
        writer.commit();
    }

    public synchronized void deleteFile(String fileName) throws IOException {
        writer.deleteDocuments(new Term("file_name", fileName));
        Set<String> old = idsByFile.remove(fileName);
        if (old != null) old.forEach(cache::remove);
        writer.commit();
    }

    public List<Document> search(String query, String fileName, int topK) throws IOException {
        if (query == null || query.isBlank() || topK < 1) return List.of();
        try (DirectoryReader reader = DirectoryReader.open(writer)) {
            IndexSearcher searcher = new IndexSearcher(reader);
            searcher.setSimilarity(new BM25Similarity());
            BooleanQuery.Builder b = new BooleanQuery.Builder();
            Query textQuery = new QueryParser("text", analyzer).parse(QueryParser.escape(query));
            Query headingQuery = new QueryParser("heading_path", analyzer).parse(QueryParser.escape(query));
            b.add(new BoostQuery(textQuery, 1.0f), BooleanClause.Occur.SHOULD);
            b.add(new BoostQuery(headingQuery, 1.4f), BooleanClause.Occur.SHOULD);
            if (fileName != null && !fileName.isBlank())
                b.add(new TermQuery(new Term("file_name", fileName)), BooleanClause.Occur.FILTER);
            TopDocs hits = searcher.search(b.build(), topK);
            List<Document> result = new ArrayList<>();
            for (ScoreDoc hit : hits.scoreDocs) {
                String id = searcher.storedFields().document(hit.doc).get("id");
                Document doc = cache.get(id);
                if (doc != null) result.add(doc);
            }
            return result;
        } catch (org.apache.lucene.queryparser.classic.ParseException e) {
            throw new IOException("Unable to parse BM25 query", e);
        }
    }

    @PreDestroy @Override public void close() throws IOException {
        writer.close(); analyzer.close(); directory.close();
    }
}