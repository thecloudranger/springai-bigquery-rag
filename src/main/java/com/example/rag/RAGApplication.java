// RAGApplication.java
package com.example.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.bigquery.*;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.Schema;
import com.google.cloud.bigquery.StandardSQLTypeName;
import com.google.cloud.bigquery.TableDefinition;
import com.google.cloud.bigquery.StandardTableDefinition;
import com.google.cloud.bigquery.Dataset;
import com.google.cloud.bigquery.DatasetId;
import com.google.cloud.bigquery.DatasetInfo;
import com.google.cloud.bigquery.TableInfo;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.PostConstruct;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@SpringBootApplication
public class RAGApplication implements WebMvcConfigurer {
    public static void main(String[] args) {
        SpringApplication.run(RAGApplication.class, args);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/static/**")
                .addResourceLocations("classpath:/static/");
    }
}

@Component
class PDFService {
    private static final Logger logger = LoggerFactory.getLogger(PDFService.class);
    
    public List<String> parseAndChunk(InputStream pdfInputStream, int chunkSize, int overlap) throws IOException {
        logger.info("Starting PDF parsing and chunking with chunkSize={}, overlap={}", chunkSize, overlap);
        try (PDDocument document = PDDocument.load(pdfInputStream)) {
            logger.info("PDF document loaded successfully, pages: {}", document.getNumberOfPages());
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(document);
            logger.info("PDF text extracted, length: {} characters", text.length());
            List<String> chunks = chunkText(text, chunkSize, overlap);
            logger.info("Text chunked into {} chunks", chunks.size());
            return chunks;
        } catch (Exception e) {
            logger.error("Error parsing PDF: {}", e.getMessage(), e);
            throw e;
        }
    }

    private List<String> chunkText(String text, int chunkSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < text.length(); i += (chunkSize - overlap)) {
            chunks.add(text.substring(i, Math.min(text.length(), i + chunkSize)));
        }
        return chunks;
    }
}

@RestController
@RequestMapping("/api")
class RAGApiController {
    private static final Logger logger = LoggerFactory.getLogger(RAGApiController.class);

    @Value("${spring.cloud.gcp.project-id}")
    private String projectId;

    @Value("${spring.cloud.gcp.region}")
    private String location;

    private final WebClient webClient;
    private final PDFService pdfService;
    private BigQuery bigQuery;
    private final ObjectMapper mapper = new ObjectMapper();

    RAGApiController(PDFService pdfService, WebClient.Builder webClientBuilder) throws IOException {
        this.pdfService = pdfService;
        this.webClient = webClientBuilder.baseUrl("https://us-central1-aiplatform.googleapis.com")
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + getAccessToken())
                .build();
    }

    @PostConstruct
    private void initializeBigQuery() {
        logger.info("Initializing BigQuery client for project: {}", projectId);
        this.bigQuery = BigQueryOptions.newBuilder()
                .setProjectId(projectId)
                .build()
                .getService();
        logger.info("BigQuery client initialized successfully");
        
        // Ensure dataset and table exist
        ensureDatasetAndTableExist();
    }
    
    private void ensureDatasetAndTableExist() {
        try {
            String datasetId = "springai_rag_dataset";
            String tableId = "doc_embeddings";
            
            // Check if dataset exists
            DatasetId dataset = DatasetId.of(projectId, datasetId);
            DatasetInfo datasetInfo = bigQuery.getDataset(datasetId);
            
            if (datasetInfo == null) {
                logger.info("Dataset {} does not exist, creating it...", datasetId);
                DatasetInfo newDataset = DatasetInfo.newBuilder(dataset)
                        .setDescription("Dataset for RAG application embeddings")
                        .build();
                bigQuery.create(newDataset);
                logger.info("Dataset {} created successfully", datasetId);
            } else {
                logger.info("Dataset {} exists", datasetId);
            }
            
            // Check if table exists
            TableId table = TableId.of(projectId, datasetId, tableId);
            TableInfo tableInfo = bigQuery.getTable(table);
            
            if (tableInfo == null) {
                logger.info("Table {} does not exist, creating it...", tableId);
                createTableWithCorrectSchema(table);
            } else {
                logger.info("Table {} exists", tableId);
                // For now, assume the table exists and let the user manually recreate if needed
                // The double[] fix should handle the data type issue
            }
            
        } catch (Exception e) {
            logger.error("Error ensuring dataset and table exist", e);
        }
    }
    
    private void createTableWithCorrectSchema(TableId table) {
        try {
            // Use a simpler approach - let BigQuery infer the schema from our data
            // The double[] array will create ARRAY<FLOAT64> automatically
            Schema schema = Schema.of(
                    Field.of("doc_id", StandardSQLTypeName.STRING),
                    Field.of("chunk_id", StandardSQLTypeName.STRING),
                    Field.of("content", StandardSQLTypeName.STRING),
                    Field.of("embedding", StandardSQLTypeName.ARRAY)
            );
            TableDefinition tableDefinition = StandardTableDefinition.of(schema);
            TableInfo newTable = TableInfo.newBuilder(table, tableDefinition).build();
            bigQuery.create(newTable);
            logger.info("Table {} created successfully", table.getTable());
        } catch (Exception e) {
            logger.error("Error creating table with correct schema", e);
        }
    }
    
    private void ensureTableExists(TableId tableId) {
        try {
            logger.info("Checking if table exists: {}", tableId);
            Table table = bigQuery.getTable(tableId);
            if (table == null) {
                logger.warn("Table {} does not exist, creating it...", tableId.getTable());
                createTableWithCorrectSchema(tableId);
                logger.info("Table {} created successfully", tableId.getTable());
            } else {
                logger.info("Table {} exists", tableId.getTable());
            }
        } catch (Exception e) {
            logger.error("Error checking/creating table {}", tableId.getTable(), e);
            // If we can't check the table, try to create it anyway
            logger.warn("Attempting to create table {} despite error", tableId.getTable());
            try {
                createTableWithCorrectSchema(tableId);
                logger.info("Table {} created successfully after error", tableId.getTable());
            } catch (Exception createError) {
                logger.error("Failed to create table {} after error", tableId.getTable(), createError);
                throw new RuntimeException("Failed to ensure table exists", createError);
            }
        }
    }

    private String getAccessToken() throws IOException {
        GoogleCredentials credentials = GoogleCredentials.getApplicationDefault()
                .createScoped(List.of("https://www.googleapis.com/auth/cloud-platform"));
        credentials.refreshIfExpired();
        return credentials.getAccessToken().getTokenValue();
    }

    @PostMapping("/upload")
    public ResponseEntity<String> embedAndStore(@RequestParam("file") MultipartFile file, 
                               @RequestParam(value = "clearTable", defaultValue = "false") boolean clearTable) throws IOException {
        logger.info("Starting file upload: {} (size: {} bytes), clearTable: {}", file.getOriginalFilename(), file.getSize(), clearTable);
        
        if (clearTable) {
            try {
                clearBigQueryTable();
                logger.info("BigQuery table cleared before upload");
            } catch (InterruptedException e) {
                logger.error("Failed to clear BigQuery table", e);
                throw new RuntimeException("Failed to clear table", e);
            }
        }
        
        List<String> chunks = pdfService.parseAndChunk(file.getInputStream(), 500, 100);
        logger.info("Processing {} chunks for embedding and storage", chunks.size());
        
        for (int i = 0; i < chunks.size(); i++) {
            String content = chunks.get(i);
            logger.debug("Processing chunk {}/{} (length: {} chars)", i + 1, chunks.size(), content.length());
            
            List<Double> embedding = fetchEmbedding(content);
            logger.debug("Generated embedding for chunk {} (dimension: {})", i + 1, embedding.size());
            
            insertIntoBigQuery("uploaded_doc", "chunk-" + i, content, embedding);
            logger.debug("Stored chunk {} in BigQuery", i + 1);
        }
        
        logger.info("Successfully uploaded and embedded file: {}", file.getOriginalFilename());
        return ResponseEntity.status(302).header("Location", "/").build();
    }

    @PostMapping("/ask")
    public List<String> ask(@RequestParam("question") String question) {
        logger.info("Processing question: {}", question);
        
        List<Double> queryEmbedding = fetchEmbedding(question);
        logger.info("Generated query embedding (dimension: {})", queryEmbedding.size());
        
        String queryVector = queryEmbedding.toString();

        // Use VECTOR_SEARCH with the correct schema
        String sql = String.format("""
            SELECT *
            FROM VECTOR_SEARCH(
              TABLE `%s.springai_rag_dataset.doc_embeddings`,
              'embedding',
              (SELECT %s AS embedding),
              top_k => 3,
              distance_type => 'COSINE'
            )
        """, projectId, queryVector);

        logger.info("Executing BigQuery vector search with SQL: {}", sql);
        QueryJobConfiguration config = QueryJobConfiguration.newBuilder(sql).build();
        TableResult result;
        try {
            result = bigQuery.query(config);
            logger.info("BigQuery query executed successfully");
        } catch (InterruptedException e) {
            logger.error("BigQuery query was interrupted", e);
            throw new RuntimeException("Query interrupted", e);
        } catch (Exception e) {
            logger.error("BigQuery query failed: {}", e.getMessage(), e);
            // Let's try a simpler query to check table structure
            String simpleSql = "SELECT * FROM springai_rag_dataset.doc_embeddings LIMIT 1";
            logger.info("Trying simple query to check table structure: {}", simpleSql);
            try {
                QueryJobConfiguration simpleConfig = QueryJobConfiguration.newBuilder(simpleSql).build();
                TableResult simpleResult = bigQuery.query(simpleConfig);
                logger.info("Simple query succeeded - table exists");
                // Log the schema
                for (Field field : simpleResult.getSchema().getFields()) {
                    logger.info("Table column: {} - {}", field.getName(), field.getType());
                }
            } catch (Exception simpleE) {
                logger.error("Simple query also failed: {}", simpleE.getMessage());
            }
            throw new RuntimeException("Query failed: " + e.getMessage(), e);
        }
        
        // First, let's see what columns are actually returned
        if (result.getSchema() != null) {
            logger.info("VECTOR_SEARCH returned columns:");
            for (Field field : result.getSchema().getFields()) {
                logger.info("  - {}: {}", field.getName(), field.getType());
            }
        }
        
        List<String> results = StreamSupport.stream(result.iterateAll().spliterator(), false)
                .map(row -> {
                    try {
                        // VECTOR_SEARCH returns data in 'base' record
                        FieldValueList baseRecord = row.get("base").getRecordValue();
                        String content = baseRecord.get("content").getStringValue();
                        
                        double distance = 0.0;
                        if (row.get("distance") != null) {
                            distance = row.get("distance").getDoubleValue();
                        }
                        
                        return String.format("Content: %s (Distance: %.4f)", content, distance);
                    } catch (Exception e) {
                        logger.error("Error processing row: {}", e.getMessage());
                        return "Error processing result row";
                    }
                })
                .collect(Collectors.toList());
        
        logger.info("Found {} relevant chunks for question", results.size());
        return results;
    }

    private List<Double> fetchEmbedding(String text) {
        logger.debug("Fetching embedding for text (length: {} chars)", text.length());
        
        String body = String.format("""
            {
              "instances": [{"content": "%s"}],
              "parameters": { "autoTruncate": true }
            }
        """, text.replace("\"", "\\\""));

        String url = String.format("/v1/projects/%s/locations/%s/publishers/google/models/gemini-embedding-001:predict", projectId, location);
        logger.debug("Calling embedding API: {}", url);
        
        String response = webClient.post()
                .uri(url)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .block();

        logger.debug("Received embedding response (length: {} chars)", response.length());

        try {
            JsonNode json = mapper.readTree(response);
            JsonNode predictionsNode = json.get("predictions");
            if (predictionsNode == null || !predictionsNode.isArray() || predictionsNode.size() == 0) {
                logger.error("No predictions found in embedding response");
                throw new RuntimeException("No predictions found in embedding response");
            }
            
            JsonNode predictionNode = predictionsNode.get(0);
            JsonNode embeddingsNode = predictionNode.get("embeddings");
            if (embeddingsNode == null) {
                logger.error("No embeddings found in prediction response");
                throw new RuntimeException("No embeddings found in prediction response");
            }
            
            JsonNode embeddingNode = embeddingsNode.get("values");
            if (embeddingNode == null) {
                logger.error("No embedding values found in embeddings response");
                throw new RuntimeException("No embedding values found in embeddings response");
            }
            
            List<Double> embedding = mapper.convertValue(embeddingNode, List.class);
            if (embedding == null) {
                logger.error("Failed to convert embedding to List<Double>");
                throw new RuntimeException("Failed to convert embedding to List<Double>");
            }
            
            logger.debug("Successfully parsed embedding (dimension: {})", embedding.size());
            return embedding;
        } catch (Exception e) {
            logger.error("Failed to parse embedding response. Response structure: {}", 
                        response.length() > 500 ? response.substring(0, 500) + "..." : response, e);
            throw new RuntimeException("Failed to parse embedding response", e);
        }
    }

    private void insertIntoBigQuery(String docId, String chunkId, String content, List<Double> embedding) {
        logger.info("Inserting into BigQuery - docId: {}, chunkId: {}, content length: {}, embedding dimension: {}", 
                    docId, chunkId, content.length(), embedding.size());
        
        // Use the full table ID with project ID to ensure consistency
        TableId tableId = TableId.of(projectId, "springai_rag_dataset", "doc_embeddings");
        logger.info("Using table ID: {}", tableId);
        
        // Ensure table exists before inserting
        logger.info("Ensuring table exists before insert...");
        ensureTableExists(tableId);
        logger.info("Table existence check completed");
        
        Map<String, Object> rowContent = new HashMap<>();
        rowContent.put("doc_id", docId);
        rowContent.put("chunk_id", chunkId);
        rowContent.put("content", content);
        // Convert List<Double> to double[] for proper BigQuery ARRAY<FLOAT64> storage
        double[] embeddingArray = new double[embedding.size()];
        for (int i = 0; i < embedding.size(); i++) {
            embeddingArray[i] = embedding.get(i).doubleValue();
        }
        rowContent.put("embedding", embeddingArray);

        InsertAllRequest insertRequest = InsertAllRequest.newBuilder(tableId)
                .addRow(chunkId, rowContent)
                .build();
        
        try {
            InsertAllResponse response = bigQuery.insertAll(insertRequest);
            if (response.hasErrors()) {
                logger.error("BigQuery insert errors for chunk {}: {}", chunkId, response.getInsertErrors());
            } else {
                logger.debug("Successfully inserted chunk {} into BigQuery", chunkId);
            }
        } catch (Exception e) {
            logger.error("Failed to insert chunk {} into BigQuery", chunkId, e);
            throw e;
        }
    }

    @GetMapping("/status")
    public Map<String, Object> getTableStatus() {
        logger.info("Checking BigQuery table status");
        Map<String, Object> status = new HashMap<>();
        
        try {
            TableId tableId = TableId.of(projectId, "springai_rag_dataset", "doc_embeddings");
            Table table = bigQuery.getTable(tableId);
            
            if (table == null) {
                status.put("exists", false);
                status.put("message", "Table does not exist");
                return status;
            }
            
            // Get row count
            String countSql = "SELECT COUNT(*) as row_count FROM springai_rag_dataset.doc_embeddings";
            QueryJobConfiguration countConfig = QueryJobConfiguration.newBuilder(countSql).build();
            TableResult countResult = bigQuery.query(countConfig);
            
            long rowCount = 0;
            for (FieldValueList row : countResult.iterateAll()) {
                rowCount = row.get("row_count").getLongValue();
                break;
            }
            
            status.put("exists", true);
            status.put("rowCount", rowCount);
            status.put("tableId", tableId.toString());
            status.put("message", String.format("Table exists with %d rows", rowCount));
            
            // Get sample data info
            if (rowCount > 0) {
                String sampleSql = "SELECT doc_id, chunk_id, LENGTH(content) as content_length FROM springai_rag_dataset.doc_embeddings LIMIT 5";
                QueryJobConfiguration sampleConfig = QueryJobConfiguration.newBuilder(sampleSql).build();
                TableResult sampleResult = bigQuery.query(sampleConfig);
                
                List<Map<String, Object>> samples = new ArrayList<>();
                for (FieldValueList row : sampleResult.iterateAll()) {
                    Map<String, Object> sample = new HashMap<>();
                    sample.put("doc_id", row.get("doc_id").getStringValue());
                    sample.put("chunk_id", row.get("chunk_id").getStringValue());
                    sample.put("content_length", row.get("content_length").getLongValue());
                    samples.add(sample);
                }
                status.put("sampleData", samples);
            }
            
        } catch (Exception e) {
            logger.error("Error checking table status", e);
            status.put("exists", false);
            status.put("error", e.getMessage());
            status.put("message", "Error checking table status");
        }
        
        return status;
    }

    @PostMapping("/clear")
    public Map<String, String> clearTable() {
        logger.info("Clearing BigQuery table");
        Map<String, String> result = new HashMap<>();
        
        try {
            clearBigQueryTable();
            result.put("status", "success");
            result.put("message", "Table cleared successfully");
        } catch (Exception e) {
            logger.error("Error clearing table", e);
            result.put("status", "error");
            result.put("message", "Error clearing table: " + e.getMessage());
        }
        
        return result;
    }

    private void clearBigQueryTable() throws InterruptedException {
        TableId tableId = TableId.of(projectId, "springai_rag_dataset", "doc_embeddings");
        
        try {
            // Try DELETE first
            String deleteSql = "DELETE FROM springai_rag_dataset.doc_embeddings WHERE TRUE";
            QueryJobConfiguration deleteConfig = QueryJobConfiguration.newBuilder(deleteSql).build();
            bigQuery.query(deleteConfig);
            logger.info("BigQuery table cleared using DELETE");
        } catch (BigQueryException e) {
            if (e.getMessage().contains("streaming buffer")) {
                logger.warn("Cannot delete from streaming buffer, dropping and recreating table instead");
                // Drop and recreate the table
                bigQuery.delete(tableId);
                
                // Wait a moment for the deletion to complete
                Thread.sleep(2000);
                
                // Recreate the table
                createTableWithCorrectSchema(tableId);
                logger.info("BigQuery table dropped and recreated");
            } else {
                throw e;
            }
        }
    }
}

@Controller
class WebController {
    @GetMapping("/")
    public String index() {
        return "index";
    }
}
