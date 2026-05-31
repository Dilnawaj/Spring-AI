package com.example.ai;


import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/ai")
public class AIController {

    private final AIService aiService;

    public AIController(AIService aiService) {
        this.aiService = aiService;
    }

    @PostMapping("/image")             // ← was @GetMapping, fixed
    public String categoryGenerator(@RequestBody BlogAI blogAI) {
        return this.aiService.getImageData(blogAI.getTitle(), blogAI.getContent());
    }
    @PostMapping("/image/category")
    public ResponseEntity<Map<String, String>> imageGenerator(@RequestBody BlogAI blogAI) {
        return ResponseEntity.ok(
                this.aiService.getImageAndCategory(
                        (!"".equals(blogAI.getTitle()) && blogAI.getTitle()!=null) ?blogAI.getTitle():"Education",
                        blogAI.getContent()
                )
        );
    }
}