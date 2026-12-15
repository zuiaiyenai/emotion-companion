package com.emotioncompanion;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

final class Followup {
    private Followup() {}

    record ProposalRequest(@NotBlank @Size(max = 36) String sourceMessageId) {}
    record ProposalInput(String text, LocalDate referenceDate) {}
    record Detected(String content, LocalDate date, LocalTime time) {}
    record Proposal(String sourceMessageId, String proof, String content, LocalDate date, LocalTime time,
                    String zoneId, String companionName, boolean enabled) {}
    record GenerateInput(String content, String context, Domain.CompanionProfile companion) {}
    record Generated(String text) {}

    record Settings(boolean enabled, @NotBlank @Size(max = 64) String zoneId, LocalTime quietStart,
                    LocalTime quietEnd, @Min(1) @Max(3) int dailyLimit) {
        static final Settings DEFAULT = new Settings(false, "Asia/Shanghai", null, null, 1);

        ZoneId zone() {
            if (!ZoneId.getAvailableZoneIds().contains(zoneId)) {
                throw new ApiException(400, "invalid_followup_zone");
            }
            return ZoneId.of(zoneId);
        }

        void validateQuietHours() {
            if ((quietStart == null) != (quietEnd == null)
                    || (quietStart != null && quietStart.equals(quietEnd))) {
                throw new ApiException(400, "invalid_quiet_hours");
            }
        }
    }

    record Confirm(@NotBlank @Size(max = 36) String sourceMessageId, @Size(max = 36) String contextMessageId,
                   @NotBlank @Size(max = 100) String proof,
                   @NotBlank @Size(max = 300) String content, @NotNull LocalDateTime localTime,
                   @NotBlank @Size(max = 64) String zoneId, boolean allowFollowup) {}
    record Edit(@NotBlank @Size(max = 300) String content, @NotNull LocalDateTime localTime) {}
    record Action(@NotBlank @Pattern(regexp = "pause|resume|cancel") String action) {}
    record Agreement(String id, String conversationId, String content, Instant plannedAt, String zoneId,
                     String status, Instant createdAt, Instant updatedAt, Instant canceledAt) {}
    record Notice(String id, String conversationId, String messageId, String text, Instant executedAt) {}
    record Candidate(String id, String owner, String conversation) {}
    record Claim(Candidate job, String token, int attempts, GenerateInput input) {}
    record SourceMessage(String text, Instant createdAt) {}

    static Instant planned(LocalDateTime local, ZoneId zone, Instant now) {
        if (local.getYear() > 9999) throw new ApiException(400, "invalid_request");
        try {
            var offsets = zone.getRules().getValidOffsets(local);
            if (offsets.size() != 1) throw new ApiException(400, "ambiguous_followup_time");
            Instant instant = local.toInstant(offsets.getFirst());
            if (!instant.isAfter(now)) throw new ApiException(400, "future_followup_time_required");
            return instant;
        } catch (DateTimeException invalid) {
            throw new ApiException(400, "invalid_request");
        }
    }
}
