package com.tomato.live.payment;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
public class PaymentController {
    private static final Pattern HEADER = Pattern.compile("t=([0-9]{1,12}),\\s*v1=([a-fA-F0-9]{64})");
    private final String secret;
    private final PaymentService payments;
    private final ObjectReader reader;

    PaymentController(@Value("${WEBHOOK_SECRET:}") String secret, PaymentService payments, ObjectMapper mapper) {
        this.secret = secret;
        this.payments = payments;
        reader = mapper.readerFor(JsonNode.class)
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    @PostMapping("/api/payments/webhook")
    public Map<String,Object> receive(@RequestHeader(value="X-Signature",defaultValue="") String signature,
                                      @RequestBody byte[] raw) throws GeneralSecurityException {
        if (secret.isBlank()) throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Webhook disabled");
        if (!verified(signature, raw)) throw new ResponseStatusException(UNAUTHORIZED,"Invalid or expired signature");
        try {
            JsonNode event = reader.readTree(raw);
            String id = event.path("id").textValue();
            JsonNode data = event.path("data");
            String order = data.path("order_id").textValue();
            JsonNode amount = data.path("amount");
            if (id == null || id.isBlank() || id.length() > 255 || id.contains("\0")
                    || !"payment.succeeded".equals(event.path("type").textValue())
                    || order == null || !amount.isNumber() || amount.decimalValue().signum() <= 0)
                throw new IllegalArgumentException();
            UUID uuid = UUID.fromString(order);
            if (!uuid.toString().equalsIgnoreCase(order)) throw new IllegalArgumentException();
            payments.confirm(id,uuid,amount.decimalValue());
            return Map.of("order_id",uuid,"payment_status","PAID");
        } catch (IOException | IllegalArgumentException ex) {
            throw new ResponseStatusException(BAD_REQUEST,"Invalid payment event");
        }
    }

    private boolean verified(String signature, byte[] raw) throws GeneralSecurityException {
        var match = HEADER.matcher(signature);
        if (!match.matches()) return false;
        long timestamp = Long.parseLong(match.group(1));
        if (Math.abs(Instant.now().getEpochSecond() - timestamp) > 300) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        mac.update((match.group(1) + ".").getBytes(StandardCharsets.US_ASCII));
        return MessageDigest.isEqual(mac.doFinal(raw),HexFormat.of().parseHex(match.group(2)));
    }
}
