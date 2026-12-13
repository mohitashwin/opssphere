package com.opssphere.incident.dto;

import java.time.Instant;

public record CommentResponse(
        Long id,
        Long authorId,
        String authorName,
        String kind,
        String body,
        Instant createdAt) {
}
