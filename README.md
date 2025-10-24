# 🧠 Spring AI + BigQuery RAG App

This project demonstrates how to build a **Retrieval-Augmented Generation (RAG)** application in **Java (Spring Boot)** using **Vertex AI embeddings**, **Apache PDFBox**, and **Google Cloud BigQuery**. It allows users to upload PDF documents, embed their contents using **Vertex AI's `gemini-embedding-001`** model, store embeddings in BigQuery, and perform semantic search + Q&A through a web interface.

---

## 🚀 Features

* **Upload PDFs** via a simple web UI with automatic chunking
* **Generate embeddings** using Vertex AI's `gemini-embedding-001` model
* **Store embeddings** in BigQuery with proper `ARRAY<FLOAT64>` schema
* **Vector similarity search** using BigQuery's `VECTOR_SEARCH` function
* **Ask natural language questions** about uploaded documents
* **Database management** - check status, clear table, conditional clearing
* **Real-time processing** with comprehensive logging
* **Responsive web interface** with modern UI

---

## 🧩 Architecture Overview

```mermaid
graph TD
    A[User Uploads PDF via Web UI] --> B[Spring Boot Controller]
    B --> C[Apache PDFBox Text Extraction]
    C --> D[Text Chunking Service]
    D --> E[Vertex AI Embeddings API]
    E --> F[BigQuery Vector Store]
    G[User Asks Question] --> H[Spring Boot API]
    H --> I[Vertex AI Embedding for Query]
    I --> J[BigQuery VECTOR_SEARCH]
    J --> K[Top 3 Chunks Returned]
    K --> L[Results Displayed on Web UI]
```

---

## 🗂️ Project Structure

```
springai-rag/
├── pom.xml                        # Maven dependencies (Spring Boot 3.1.0, Java 17)
├── src/
│   └── main/
│       ├── java/com/example/rag/
│       │   └── RAGApplication.java   # Main Spring Boot app (Controller + Service + PDF processing)
│       └── resources/
│           ├── templates/
│           │   └── index.html        # Web UI with database management
│           ├── static/               # CSS and JavaScript
│           └── application.properties# Configuration
└── README.md                        # This file
```

---

## 🧰 Prerequisites

1. **Java 17 or later**
2. **Maven** (v3.8+)
3. **Google Cloud SDK**
4. **Enable APIs** in your GCP Project:
   * Vertex AI API
   * BigQuery API
5. **Set up authentication** locally:
   ```bash
   gcloud auth application-default login
   ```

---

## ⚙️ Configuration

### 1️⃣ Copy the example configuration file:
```bash
cp application.properties.example src/main/resources/application.properties
```

### 2️⃣ Update the required values in `application.properties`:
```properties
spring.cloud.gcp.project-id=your-project-id
spring.cloud.gcp.region=us-central1
server.port=8080
```

**Note:** 
- The `application.properties` file is gitignored for security
- The application automatically creates the BigQuery dataset (`springai_rag_dataset`) and table (`doc_embeddings`) with the correct schema on first run
- See `application.properties.example` for all available configuration options with detailed comments

---

## 🏗️ Build and Run Locally

### 1️⃣ Build the app
```bash
mvn clean compile
```

### 2️⃣ Run the app
```bash
mvn spring-boot:run
```

### 3️⃣ Open in browser
Navigate to [http://localhost:8080](http://localhost:8080)

---

## 🎯 How to Use

### **Upload a PDF:**
1. Click "Choose File" and select a PDF document
2. Optionally check "Clear existing data before upload"
3. Click "Upload & Process"
4. The system will:
   - Extract text using Apache PDFBox
   - Chunk text into 500-character segments with 100-character overlap
   - Generate embeddings using Vertex AI
   - Store everything in BigQuery

### **Ask Questions:**
1. Type your question in the "Ask a Question" field
2. Click "Ask"
3. Get the top 3 most relevant chunks with similarity scores

### **Database Management:**
- **Check Status**: See table information and sample data
- **Clear Table**: Remove all data (handles streaming buffer issues)

---

## 🧮 Technical Details

### **BigQuery Schema:**
```sql
CREATE TABLE springai_rag_dataset.doc_embeddings (
  doc_id STRING,
  chunk_id STRING,
  content STRING,
  embedding ARRAY<FLOAT64>  -- 3072-dimensional embeddings
);
```

### **Vector Search Query:**
```sql
SELECT *
FROM VECTOR_SEARCH(
  TABLE `project-id.springai_rag_dataset.doc_embeddings`,
  'embedding',
  (SELECT [0.12, 0.54, -0.23, ...] AS embedding),
  top_k => 3,
  distance_type => 'COSINE'
);
```

### **Key Features:**
- **Automatic table creation** with correct schema
- **Streaming buffer handling** for table clearing
- **Robust error handling** with detailed logging
- **Table existence checks** before operations
- **Distance-based similarity scoring**

---

## 🧠 Key Components

| Component                   | Purpose                                  |
| --------------------------- | ---------------------------------------- |
| **Vertex AI Embeddings**    | Generates 3072-dimensional embeddings using `gemini-embedding-001` |
| **Apache PDFBox**           | Parses and extracts text from PDF files  |
| **BigQuery VECTOR_SEARCH**  | Performs vector similarity search       |
| **Spring Boot WebFlux**     | Handles HTTP requests and responses     |
| **Thymeleaf**               | Provides responsive web UI              |

---

## 🔧 Troubleshooting

### **Common Issues:**

1. **"Table not found" errors:**
   - The app automatically creates tables on first run
   - Check your project ID in `application.properties`

2. **Authentication errors:**
   - Run `gcloud auth application-default login`
   - Ensure Vertex AI and BigQuery APIs are enabled

3. **Embedding generation fails:**
   - Check your GCP project has Vertex AI API enabled
   - Verify your region is `us-central1`

4. **Streaming buffer errors when clearing:**
   - The app automatically handles this by dropping and recreating the table

---

## 🧭 Future Enhancements

* Integrate Vertex Gemini chat models for full conversational RAG
* Add support for multiple document types (DOCX, TXT, etc.)
* Implement user authentication and data isolation
* Add streaming responses for better UX
* Support for larger documents with better chunking strategies

---

## 📊 Performance Notes

- **Embedding dimension**: 3072 (Vertex AI `gemini-embedding-001`)
- **Chunk size**: 500 characters with 100-character overlap
- **Search results**: Top 3 most similar chunks
- **Distance metric**: Cosine similarity
- **Processing**: Sequential (can be optimized for parallel processing)

---

**Author:** Mohammed Fazalullah (Faz)  
**License:** Apache 2.0  
**Tags:** Spring Boot · Vertex AI · BigQuery · RAG · PDFBox · Vector Search · Java 17