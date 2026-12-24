package com.eventbooking.controller;

import com.eventbooking.service.Actor;
import com.eventbooking.service.ImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequiredArgsConstructor
public class ImageController {
    private final ImageService imageService;

    /** Organizer/admin uploads a poster (access set in SecurityConfig for /api/organizer/**). */
    @PostMapping(value = "/api/organizer/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, String> upload(@RequestParam("file") MultipartFile file,
                                      @AuthenticationPrincipal Jwt jwt) throws IOException {
        long id = imageService.store(Actor.from(jwt).userId(), file.getBytes());
        return Map.of("url", "/media/" + id);
    }

    /** Public: posters appear on event pages and in link previews. Images never change, so cache hard. */
    @GetMapping("/media/{id:\\d{1,18}}")
    public ResponseEntity<byte[]> image(@PathVariable long id) {
        return imageService.load(id)
                .map(image -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(image.contentType()))
                        // An unattached upload stops being served after a day, so it mustn't be cached for a year.
                        .cacheControl(image.attached()
                                ? CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic().immutable()
                                : CacheControl.noStore())
                        .header("X-Content-Type-Options", "nosniff")
                        .header("Content-Security-Policy", "default-src 'none'; sandbox")
                        .body(image.data()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
