package com.eventbooking.controller;

import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.PagedResponse;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.service.EventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Event moderation. Access is restricted to ADMIN in SecurityConfig (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/events")
@RequiredArgsConstructor
public class AdminEventController {
    private final EventService eventService;

    @GetMapping
    public PagedResponse<EventDto.Response> list(@RequestParam(required = false) ApprovalStatus approval,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return eventService.listForReview(approval, page, size);
    }

    @PostMapping("/{id}/approve")
    public EventDto.Response approve(@PathVariable Long id) {
        return eventService.approve(id);
    }

    @PostMapping("/{id}/reject")
    public EventDto.Response reject(@PathVariable Long id, @Valid @RequestBody EventDto.RejectRequest request) {
        return eventService.reject(id, request.getReason());
    }
}
