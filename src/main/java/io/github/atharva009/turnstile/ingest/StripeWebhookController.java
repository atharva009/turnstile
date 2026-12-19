package io.github.atharva009.turnstile.ingest;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C1 Receiver: POST /webhooks/stripe. Order (DESIGN-CONTEXT section 4): size
 * check, signature check, parse, one transaction (C2 + C3), commit, respond.
 *
 * <pre>
 *   body over 512 KB                      413  before any DB work
 *   bad signature or timestamp            400  no row
 *   inserted (including rejection rows)   200  after commit
 *   duplicate event_id                    200  nothing written
 *   mode mismatch                         200  after the 'wrong mode' row commits
 *   commit or storage failure             500  never 4xx, never 200
 * </pre>
 */
@RestController
public class StripeWebhookController {

    public static final int MAX_BODY_BYTES = 512 * 1024;
    private static final Logger log = LoggerFactory.getLogger(StripeWebhookController.class);

    private final StripeSignatureVerifier verifier;
    private final IngestService ingest;

    public StripeWebhookController(StripeSignatureVerifier verifier, IngestService ingest) {
        this.verifier = verifier;
        this.ingest = ingest;
    }

    @PostMapping(path = "/webhooks/stripe")
    public ResponseEntity<String> receive(HttpServletRequest request) throws IOException {
        long declared = request.getContentLengthLong();
        if (declared > MAX_BODY_BYTES) {
            return text(HttpStatus.PAYLOAD_TOO_LARGE, "body over 512 KB");
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            return text(HttpStatus.PAYLOAD_TOO_LARGE, "body over 512 KB");
        }
        if (!verifier.verify(body, request.getHeader("Stripe-Signature"))) {
            return text(HttpStatus.BAD_REQUEST, "signature verification failed");
        }
        StripeEvent event;
        try {
            event = StripeEvent.parse(body);
        } catch (StripeEvent.MalformedEventException e) {
            return text(HttpStatus.BAD_REQUEST, "malformed event: " + e.getMessage());
        }
        IngestService.Outcome outcome;
        try {
            outcome = ingest.ingest(event);
        } catch (RuntimeException e) {
            // The transaction did not commit: never acknowledge (P1).
            log.error("ingest failed for event {}: {}", event.id(), e.toString());
            return text(HttpStatus.INTERNAL_SERVER_ERROR, "storage failure");
        }
        if (outcome.duplicate()) {
            return text(HttpStatus.OK, "duplicate");
        }
        return text(HttpStatus.OK, outcome.reason() == null ? outcome.status() : outcome.status() + ": "
                + outcome.reason().text());
    }

    private static ResponseEntity<String> text(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(MediaType.TEXT_PLAIN).body(body);
    }
}
