package com.eventbooking.web;

import com.eventbooking.dto.CertificateDto;
import com.eventbooking.service.CertificateService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

/**
 * Public certificate check: /c/{code}. The ID printed on every certificate leads here, so a
 * college office or employer can confirm it was really issued. Plain server-rendered HTML, no
 * sign-in, not indexed by search engines.
 */
@RestController
@RequiredArgsConstructor
public class CertificatePageController {

    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);

    private final CertificateService certificateService;

    /** The form on the page submits ?code=...; send it to the canonical address. */
    @GetMapping("/c")
    public ResponseEntity<String> lookup(@RequestParam(required = false) String code) {
        String clean = code == null ? "" : code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (clean.isEmpty()) {
            return page(HttpStatus.OK, null, "");
        }
        if (clean.length() > 20) {
            clean = clean.substring(0, 20);
        }
        return ResponseEntity.status(HttpStatus.SEE_OTHER).header(HttpHeaders.LOCATION, "/c/" + clean).build();
    }

    @GetMapping("/c/{code}")
    public ResponseEntity<String> check(@PathVariable String code) {
        Optional<CertificateDto.Verification> found = code.length() > 20 ? Optional.empty() : certificateService.verify(code);
        return found.map(v -> page(HttpStatus.OK, v, code))
                .orElseGet(() -> page(HttpStatus.NOT_FOUND, null, code));
    }

    private ResponseEntity<String> page(HttpStatus status, CertificateDto.Verification v, String typed) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer")
                .contentType(HTML)
                .body(render(v, typed));
    }

    static String render(CertificateDto.Verification v, String typed) {
        StringBuilder body = new StringBuilder();
        if (v != null) {
            String kind = "award".equals(v.kind()) ? "Certificate of achievement" : "Certificate of participation";
            body.append("<p class=\"status ok\"><span aria-hidden=\"true\">&#10003;</span> Valid certificate</p>")
                .append("<p class=\"kind\">").append(e(kind)).append("</p>")
                .append("<h1><mark>").append(e(v.recipientName())).append("</mark></h1>");
            if (v.title() != null) {
                body.append("<p class=\"award\">").append(e(v.title())).append("</p>");
            }
            body.append("<dl>")
                .append(row("Event", v.eventPublic()
                        ? "<a href=\"" + e(Slugs.eventPath(v.eventId(), v.eventName())) + "\">" + e(v.eventName()) + "</a>"
                        : e(v.eventName())))
                .append(row("Date", v.eventDate() == null ? "" : e(v.eventDate().format(DATE))))
                .append(row("Venue", e(place(v))))
                .append(row("Organiser", e(v.hostName())))
                .append(row("Certificate ID", "<code>" + e(format(v.code())) + "</code>"))
                .append("</dl>")
                .append("<p class=\"note\">Issued through Evently on behalf of the organiser. ")
                .append("If the details on the paper or PDF don't match this page, it isn't genuine.</p>");
        } else if (typed != null && !typed.isBlank()) {
            body.append("<p class=\"status bad\">We couldn't find this certificate</p>")
                .append("<p>Check the ID: it's 10 letters and numbers, printed at the bottom left of the certificate, ")
                .append("like <code>7KQ2M-9XD3P</code>. A certificate also stops showing here if the organiser ")
                .append("withdraws it.</p>");
        } else {
            body.append("<h1>Check a certificate</h1>")
                .append("<p>Type the ID printed at the bottom left of an Evently certificate.</p>");
        }
        body.append("<form action=\"/c\" method=\"get\"><label for=\"code\">Certificate ID</label>")
            .append("<div class=\"row\"><input id=\"code\" name=\"code\" autocomplete=\"off\" autocapitalize=\"characters\" ")
            .append("spellcheck=\"false\" maxlength=\"24\" placeholder=\"7KQ2M-9XD3P\" value=\"")
            .append(v == null && typed != null ? e(typed) : "").append("\"><button>Check</button></div></form>");

        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"robots\" content=\"noindex,nofollow\">"
                + "<title>" + (v != null ? e(v.recipientName()) + " – certificate" : "Check a certificate") + " · Evently</title>"
                + "<link rel=\"icon\" href=\"/favicon.svg\" type=\"image/svg+xml\">"
                + "<style>" + CSS + "</style></head><body><main class=\"pass\">"
                + "<a class=\"brand\" href=\"/\">Evently</a>" + body + "</main></body></html>";
    }

    private static String row(String label, String valueHtml) {
        return valueHtml == null || valueHtml.isBlank() ? "" : "<div><dt>" + label + "</dt><dd>" + valueHtml + "</dd></div>";
    }

    private static String place(CertificateDto.Verification v) {
        String venue = v.venue() == null ? "" : v.venue().trim();
        String city = v.city() == null ? "" : v.city().trim();
        if (city.isEmpty() || venue.toLowerCase(Locale.ROOT).contains(city.toLowerCase(Locale.ROOT))) return venue;
        return venue.isEmpty() ? city : venue + ", " + city;
    }

    private static String format(String code) {
        return code != null && code.length() == 10 ? code.substring(0, 5) + "-" + code.substring(5) : code;
    }

    private static String e(String s) {
        return s == null ? "" : EventPageRenderer.escape(s);
    }

    private static final String CSS = """
            @font-face{font-family:Anek;font-weight:100 800;font-stretch:75% 125%;font-display:swap;
              src:url(/fonts/anek-latin-standard-normal.woff2) format("woff2")}
            *{box-sizing:border-box}
            body{margin:0;min-height:100vh;display:grid;place-items:center;padding:24px 16px;background:#f4f6fb;
              color:#1E2128;font:16px/1.5 Anek,system-ui,sans-serif}
            .pass{width:100%;max-width:560px;background:#fff;border:1px solid #DCE3F2;border-left:10px solid #2442B8;
              border-radius:14px;padding:28px 28px 24px;box-shadow:0 1px 0 #DCE3F2}
            .brand{display:inline-block;font-weight:760;font-stretch:75%;font-size:24px;color:#2442B8;text-decoration:none;margin-bottom:18px}
            h1{font-weight:760;font-stretch:75%;font-size:clamp(32px,8vw,46px);line-height:1.05;margin:4px 0 10px}
            mark{background:linear-gradient(transparent 52%,#FFE45C 52%,#FFE45C 88%,transparent 88%);color:inherit;padding:0 4px}
            .status{font-weight:620;margin:0 0 6px}
            .status.ok{color:#1d7a46}.status.bad{color:#D4383A;font-size:20px}
            .kind{color:#2442B8;font-weight:620;margin:0}
            .award{font-size:20px;font-weight:620;margin:0 0 6px}
            dl{margin:18px 0;border-top:1px dashed #B9C6E6}
            dl div{display:grid;grid-template-columns:130px 1fr;gap:12px;padding:10px 0;border-bottom:1px dashed #B9C6E6}
            dt{color:#666C79}dd{margin:0;font-weight:520}
            a{color:#2442B8}
            code{font:620 15px/1 ui-monospace,SFMono-Regular,Menlo,monospace;letter-spacing:.04em;white-space:nowrap}
            .note{color:#666C79;font-size:14px}
            form{margin-top:20px}label{display:block;color:#666C79;font-size:14px;margin-bottom:6px}
            .row{display:flex;gap:8px}
            input{flex:1;min-width:0;font:600 17px/1 ui-monospace,Menlo,monospace;letter-spacing:.06em;text-transform:uppercase;
              padding:12px 14px;border:1px solid #B9C6E6;border-radius:10px}
            input:focus{outline:none;border-color:#2442B8;box-shadow:0 0 0 3px rgba(36,66,184,.15)}
            button{font:620 16px/1 Anek,system-ui,sans-serif;background:#2442B8;color:#fff;border:0;border-radius:10px;padding:0 20px;cursor:pointer}
            @media (max-width:480px){dl div{grid-template-columns:1fr;gap:2px}.pass{padding:22px 18px}}
            """;
}
