package com.jobfitax.backend.jobsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class UsageControllerTest {
    private final Instant now = Instant.parse("2026-11-05T09:00:00Z");
    private UsageEventRequest request(String type, String category, Instant at, UUID searchId,
                                      String source, String posting, JobSearchRequest criteria) {
        return new UsageEventRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                category, type, at, searchId, source, posting, criteria, null);
    }

    @Test void adClicksRequireAKnownBannerAndNeverBecomePostingClicks() {
        for (int banner : List.of(1048386, 1048387)) {
            var request = new UsageEventRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                    "part_time", "coupang_ad_click", now, null, null, null, null, banner);
            assertThat(UsageController.event(request, now)).containsEntry("ad_banner_id", banner)
                    .containsEntry("event_type", "coupang_ad_click").doesNotContainKeys("source", "posting_id", "search_criteria");
        }
        for (Integer banner : new Integer[]{null, 123}) {
            var invalid = new UsageEventRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                    "jobs", "coupang_ad_click", now, null, null, null, null, banner);
            assertThatThrownBy(() -> UsageController.event(invalid, now)).isInstanceOf(ResponseStatusException.class);
        }
        var invalidCategory = new UsageEventRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "homes", "coupang_ad_click", now, null, null, null, null, 1048386);
        assertThatThrownBy(() -> UsageController.event(invalidCategory, now)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void preservesCategoryAndAnonymousContextForAllThreeSections() {
        for (String category : List.of("jobs", "part_time", "homes")) {
            var request = request("page_view", category, now, null, null, null, null);
            var event = UsageController.event(request, now);
            assertThat(event.get("visitor_id")).isEqualTo(request.visitorId());
            assertThat(event.get("session_id")).isEqualTo(request.sessionId());
            assertThat(event.get("category")).isEqualTo(category);
            assertThat(event).doesNotContainKeys("ip", "email", "url", "user_agent");
        }
    }

    @Test void validatesContextsAndRedactsSearchHistory() {
        var criteria = new JobSearchRequest("Java dev@example.com", List.of("I000"), "ANY",
                null, null, "ANY", List.of());
        var search = request("search_click", "jobs", now, UUID.randomUUID(), null, null, criteria);
        assertThat(UsageController.event(search, now).get("search_criteria").toString())
                .contains("Java [email]").doesNotContain("dev@example.com");
        assertThatThrownBy(() -> UsageController.event(request("posting_click", "jobs", now,
                null, null, null, null), now)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> UsageController.event(request("page_view", "jobs",
                now.minusSeconds(86401), null, null, null, null), now))
                .isInstanceOf(ResponseStatusException.class);
        var recorder = mock(SearchAnalyticsRecorder.class);
        var current = request("page_view", "jobs", Instant.now(), null, null, null, null);
        new UsageController(recorder).record(current);
        verify(recorder).recordUsage(anyMap());
    }

    @Test void cancellationRequiresTheOriginalSearchAndPreservesItsContext() {
        var criteria = new JobSearchRequest("Java", List.of("I000"), "ANY", null, null, "ANY", List.of());
        var searchId = UUID.randomUUID();
        var cancellation = UsageController.event(request("search_cancel", "jobs", now, searchId, null, null, criteria), now);
        assertThat(cancellation).containsEntry("event_type", "search_cancel").containsEntry("search_id", searchId);
        assertThat(cancellation.get("search_criteria").toString()).contains("Java");
        assertThatThrownBy(() -> UsageController.event(request("search_cancel", "jobs", now, null, null, null, criteria), now))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test void recordsRegionOnlyPartTimeSearchWithoutAllowingEmptyCareerSearch() {
        var criteria = new JobSearchRequest("", List.of("I000_I010"), "ANY", null, null,
                "ANY", List.of(), "I0100050", "개포동");
        var search = request("search_click", "part_time", now, UUID.randomUUID(), null, null, criteria);
        assertThat(UsageController.event(search, now).get("search_criteria").toString())
                .contains("I000_I010").contains("neighborhood_id=I0100050").contains("neighborhood_name=개포동");
        assertThatThrownBy(() -> UsageController.event(request("search_click", "jobs", now,
                UUID.randomUUID(), null, null, criteria), now)).isInstanceOf(ResponseStatusException.class);
        var empty = new JobSearchRequest("  ", List.of(), "ANY", null, null, "ANY", List.of());
        assertThatThrownBy(() -> UsageController.event(request("search_click", "part_time", now,
                UUID.randomUUID(), null, null, empty), now)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void recordsEachSelectedDistrictAndDongInSearchHistory() {
        var criteria = new JobSearchRequest("", List.of("B000_B070", "I000_I010"), "ANY", null, null,
                "ANY", List.of(), null, null, List.of(
                        new JobSearchRequest.Location("B000_B070", "B0700130", "인창동"),
                        new JobSearchRequest.Location("I000_I010", "I0100050", "개포동")));
        var search = request("search_click", "part_time", now, UUID.randomUUID(), null, null, criteria);
        assertThat(UsageController.event(search, now).get("search_criteria").toString())
                .contains("locations=[").contains("region_id=B000_B070").contains("neighborhood_name=인창동")
                .contains("region_id=I000_I010").contains("neighborhood_name=개포동");
    }
}
