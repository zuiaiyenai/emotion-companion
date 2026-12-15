package com.emotioncompanion;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class AgreementProof {
    private final SecretKeySpec key;

    AgreementProof(@Value("${companion.agent.token}") String secret) {
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    String issue(String owner, String conversation, String source, Instant now) {
        long until = now.plusSeconds(1800).getEpochSecond();
        return until + "." + sign(owner, conversation, source, until);
    }

    void require(String owner, String conversation, String source, String proof, Instant now) {
        try {
            int dot = proof.indexOf('.');
            long until = Long.parseLong(proof.substring(0, dot));
            if (until > now.getEpochSecond() && MessageDigest.isEqual(
                    sign(owner, conversation, source, until).getBytes(StandardCharsets.US_ASCII),
                    proof.substring(dot + 1).getBytes(StandardCharsets.US_ASCII))) return;
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
            // An invalid proof is treated as an expired proposal.
        }
        throw new ApiException(409, "agreement_proposal_expired");
    }

    private String sign(String owner, String conversation, String source, long until) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            String value = String.join("|", "companion-followup-v1", owner, conversation, source, Long.toString(until));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
