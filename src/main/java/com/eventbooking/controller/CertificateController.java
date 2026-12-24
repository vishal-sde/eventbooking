package com.eventbooking.controller;

import com.eventbooking.dto.CertificateDto;
import com.eventbooking.service.Actor;
import com.eventbooking.service.CertificateService;
import com.eventbooking.web.PublicUrls;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Certificates: attendees download theirs; organizers manage awards and download them all. */
@RestController
@RequiredArgsConstructor
public class CertificateController {

    private static final MediaType PDF = MediaType.APPLICATION_PDF;

    private final CertificateService certificateService;
    private final PublicUrls publicUrls;

    @GetMapping("/api/bookings/{reference}/certificates")
    public List<CertificateDto.Item> list(@PathVariable String reference, @AuthenticationPrincipal Jwt jwt) {
        return certificateService.forBooking(reference, Actor.from(jwt));
    }

    @GetMapping("/api/bookings/{reference}/certificates/{code}")
    public ResponseEntity<byte[]> download(@PathVariable String reference, @PathVariable String code,
                                           @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        CertificateService.Pdf pdf = certificateService.pdf(reference, code, Actor.from(jwt), publicUrls.base(request));
        return ResponseEntity.ok()
                .contentType(PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(pdf.fileName(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(pdf.bytes());
    }

    @GetMapping("/api/organizer/events/{eventId}/certificates")
    public CertificateDto.Overview overview(@PathVariable Long eventId, @AuthenticationPrincipal Jwt jwt) {
        return certificateService.overview(eventId, Actor.from(jwt));
    }

    @PutMapping("/api/organizer/events/{eventId}/certificates")
    public CertificateDto.Overview updateSettings(@PathVariable Long eventId, @Valid @RequestBody CertificateDto.Settings settings,
                                                  @AuthenticationPrincipal Jwt jwt) {
        return certificateService.updateSettings(eventId, settings, Actor.from(jwt));
    }

    @PostMapping("/api/organizer/events/{eventId}/awards")
    @ResponseStatus(HttpStatus.CREATED)
    public CertificateDto.Award addAward(@PathVariable Long eventId, @Valid @RequestBody CertificateDto.AwardRequest request,
                                         @AuthenticationPrincipal Jwt jwt) {
        return certificateService.addAward(eventId, request, Actor.from(jwt));
    }

    @DeleteMapping("/api/organizer/events/{eventId}/awards/{awardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAward(@PathVariable Long eventId, @PathVariable Long awardId, @AuthenticationPrincipal Jwt jwt) {
        certificateService.removeAward(eventId, awardId, Actor.from(jwt));
    }

    /**
     * Every certificate of the event in one ZIP. Permissions and content are settled first (so
     * errors still come back as normal JSON); the PDFs are then drawn and streamed one by one.
     */
    @GetMapping("/api/organizer/events/{eventId}/certificates.zip")
    public void downloadAll(@PathVariable Long eventId, @AuthenticationPrincipal Jwt jwt,
                            HttpServletRequest request, HttpServletResponse response) throws IOException {
        List<CertificateService.Named> all = certificateService.allForEvent(eventId, Actor.from(jwt), publicUrls.base(request));
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename("certificates-event-" + eventId + ".zip").build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        try (ZipOutputStream zip = new ZipOutputStream(response.getOutputStream())) {
            zip.setLevel(1);   // PDFs are already compressed
            for (CertificateService.Named named : all) {
                zip.putNextEntry(new ZipEntry(named.fileName()));
                zip.write(certificateService.render(named.data()));
                zip.closeEntry();
            }
        }
    }
}
