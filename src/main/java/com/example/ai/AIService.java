package com.example.ai;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.util.*;

@Service
public class AIService {

    private static final Logger logger = LoggerFactory.getLogger(AIService.class);

    private final ChatClient chatClient;
    private final S3Client s3Client;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${pexels.api.key}")
    private String pexelsApiKey;

    @Value("${aws.s3.bucket-name}")
    private String bucketName;

    // Constructor injection — add S3Client here
    public AIService(ChatClient chatClient, S3Client s3Client) {
        this.chatClient = chatClient;
        this.s3Client = s3Client;
    }

    // ── Existing: unchanged ──────────────────────────────────────────
    public String askAI(String question) {
        return chatClient.call(question);
    }

    public String getCategoryName(String postTitle, String postContent) {
        List<String> categories = new ArrayList<>();
        categories.add("Education");
        categories.add("Health & Fitness");
        categories.add("Technology");
        categories.add("Lifestyle");
        categories.add("Travel");
        categories.add("Food & Recipes");
        categories.add("Finance & Investment");
        categories.add("Fashion & Beauty");
        categories.add("Business & Entrepreneurship");
        categories.add("Entertainment");

        String categoryString = String.join(", ", categories);

        String question = "I am providing you a Blog's title and its content. " +
                "Your job is to find the correct category among the following categories: " + categoryString + ". " +
                "Return ONLY the category name, a single word, nothing else." +
                "Blog Title: " + postTitle + ". " +
                "Blog Content: " + postContent;

        return chatClient.call(question);
    }

    // ── New: extract keyword via AI ──────────────────────────────────
    public String extractImageKeyword(String postTitle, String postContent) {
        String prompt = """
                Based on the blog post title and content below, give me ONE short keyword or phrase
                (max 3 words) for finding a relevant stock photo.
                Return ONLY the keyword. No explanation, no punctuation, no extra words.
                
                Title: %s
                Content: %s
                """.formatted(postTitle, postContent.substring(0, Math.min(500, postContent.length())));

        return chatClient.call(prompt).trim();
    }


    public Map<String, String> getImageAndCategory(String title, String content) {
        Map<String, String> json = new HashMap<>();
        String categoryName = getCategoryName(title, content);
        json.put("category", (!"".equals(categoryName) && categoryName != null) ? categoryName : "Education");
        json.put("image", getImageData(title, content));
        return json;
    }

    // ── New: main method called by AIController ──────────────────────
    // Full pipeline: AI keyword → Pexels → download → S3 upload → return URL
    public String getImageData(String title, String content) {
        // Step 1: AI extracts best keyword
        String keyword = extractImageKeyword(title, content);
        logger.info("AI extracted keyword: {}", keyword);

        // Step 2: Fetch image URL from Pexels API
        String pexelsImageUrl = fetchImageUrlFromPexels(keyword);
        if (pexelsImageUrl == null) {
            logger.warn("No Pexels image found for keyword: {}", keyword);
            return null;
        }

        // Step 3: Download image bytes — WITH User-Agent to bypass Cloudflare block
        byte[] imageBytes = downloadImageBytes(pexelsImageUrl);
        if (imageBytes == null || imageBytes.length == 0) {
            logger.warn("Empty image downloaded for keyword: {}", keyword);
            return null;
        }

        // Step 4: Upload to S3
        return uploadToS3(imageBytes, keyword);
    }

    // ── New private method: download with proper headers ──────────────
    private byte[] downloadImageBytes(String imageUrl) {
        try {
            HttpHeaders headers = new HttpHeaders();
            // Mimic a real browser — Cloudflare blocks requests without this
            headers.set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
            headers.set("Accept", "image/webp,image/apng,image/*,*/*;q=0.8");
            headers.set("Accept-Language", "en-US,en;q=0.9");
            headers.set("Referer", "https://www.pexels.com/");  // important — tells Pexels it's coming from their own site

            HttpEntity<Void> entity = new HttpEntity<>(headers);

            ResponseEntity<byte[]> response = restTemplate.exchange(
                    imageUrl,
                    HttpMethod.GET,
                    entity,
                    byte[].class
            );

            return response.getBody();

        } catch (Exception e) {
            logger.error("Image download failed for URL: {}", imageUrl, e);
            return null;
        }
    }

    // ── Private: fetch image URL from Pexels ─────────────────────────
    private String fetchImageUrlFromPexels(String keyword) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("Authorization", pexelsApiKey);
            HttpEntity<Void> entity = new HttpEntity<>(headers);

            String url = "https://api.pexels.com/v1/search?query="
                    + keyword.replace(" ", "%20")
                    + "&per_page=1&orientation=landscape";

            ResponseEntity<Map> response = restTemplate.exchange(
                    url, HttpMethod.GET, entity, Map.class
            );

            if (response.getBody() != null) {
                List<Map> photos = (List<Map>) response.getBody().get("photos");
                if (photos != null && !photos.isEmpty()) {
                    Map src = (Map) photos.get(0).get("src");
                    return (String) src.get("large");
                }
            }
        } catch (Exception e) {
            logger.error("Pexels API call failed for keyword: {}", keyword, e);
        }
        return null;
    }

    // ── Private: upload to S3 — mirrors your FileServieImpl exactly ──
    private String uploadToS3(byte[] imageBytes, String keyword) {
        try {
            String fileName = UUID.randomUUID() + ".jpg";
            String s3Key = "blog-images/" + fileName; // same path as FileServieImpl

            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(s3Key)
                    .contentType("image/jpeg")
                    .build();

            s3Client.putObject(putRequest, RequestBody.fromBytes(imageBytes));

            // Same URL format as your FileServieImpl.uploadImage()
            String s3Url = "https://" + bucketName + ".s3.amazonaws.com/" + s3Key;
            logger.info("Image uploaded to S3: {}", s3Url);
            return s3Url;

        } catch (Exception e) {
            logger.error("S3 upload failed", e);
            return null;
        }
    }


}