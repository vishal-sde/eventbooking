package com.eventbooking.job;

import com.eventbooking.service.ImageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hourly: removes uploaded images that aren't the poster of any event after a day. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ImageCleanupJob {

    private final ImageService imageService;

    @Scheduled(cron = "0 17 * * * *")
    public void deleteOrphans() {
        int deleted = imageService.deleteOrphans();
        if (deleted > 0) {
            log.info("Deleted {} unused uploaded images", deleted);
        }
    }
}
