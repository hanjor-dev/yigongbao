package com.yigongbao.module.backup.restore.controller;

import com.yigongbao.module.backup.restore.RestoreSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RestoreControllerTest {
    private RestoreSessionService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(RestoreSessionService.class);
        when(service.prepare(anyLong(), any(), anyString())).thenReturn(new RestoreSessionService.RestoreSession(
                "session-1", 7L, "PREPARED", "revision", "manifest-sha", "relation-set",
                "signed-plan", Map.of(), Map.of(), List.of(), null));
        mockMvc = MockMvcBuilders.standaloneSetup(new RestoreController(service)).build();
    }

    @Test
    void mapsAllV2PrepareEvidenceIntoTheImmutableRestorePlan() throws Exception {
        mockMvc.perform(post("/internal/restore/v1/orders/{orderId}/prepare", 7L)
                        .header("Idempotency-Key", "prepare-v2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "manifestRevision":"revision",
                                  "manifestSha256":"manifest-sha",
                                  "conflictPolicy":"REJECT",
                                  "requestDigest":"request-digest",
                                  "assetSetDigest":"asset-set",
                                  "relationSetHash":"relation-set",
                                  "manifestSchemaVersion":2,
                                  "backupCompleteness":"INCOMPLETE",
                                  "relationshipStateHash":"relationship-state",
                                  "relationGaps":[{
                                    "relationKind":"ORDER_ATTACHMENT",
                                    "sourceRecordId":"88",
                                    "relationOwnerKey":"order:7",
                                    "relationValue":"drawing",
                                    "originalFileId":"19",
                                    "reasonCode":"FILE_MISSING",
                                    "reason":"source object absent",
                                    "relationHash":"gap-hash"
                                  }],
                                  "assets":[]
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<RestoreSessionService.PrepareCommand> command =
                ArgumentCaptor.forClass(RestoreSessionService.PrepareCommand.class);
        verify(service).prepare(org.mockito.ArgumentMatchers.eq(7L), command.capture(),
                org.mockito.ArgumentMatchers.eq("prepare-v2"));
        assertThat(command.getValue().manifestSchemaVersion()).isEqualTo(2);
        assertThat(command.getValue().backupCompleteness()).isEqualTo("INCOMPLETE");
        assertThat(command.getValue().relationshipStateHash()).isEqualTo("relationship-state");
        assertThat(command.getValue().relationGaps()).singleElement()
                .extracting(RestoreSessionService.RelationGap::relationHash)
                .isEqualTo("gap-hash");
    }

    @Test
    void keepsLegacyV1PrepareDefaultsWhenV2EvidenceIsAbsent() throws Exception {
        mockMvc.perform(post("/internal/restore/v1/orders/{orderId}/prepare", 7L)
                        .header("Idempotency-Key", "prepare-v1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "manifestRevision":"revision",
                                  "manifestSha256":"manifest-sha",
                                  "conflictPolicy":"REJECT",
                                  "requestDigest":"request-digest",
                                  "assetSetDigest":"asset-set",
                                  "relationSetHash":"relation-set",
                                  "assets":[]
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<RestoreSessionService.PrepareCommand> command =
                ArgumentCaptor.forClass(RestoreSessionService.PrepareCommand.class);
        verify(service).prepare(org.mockito.ArgumentMatchers.eq(7L), command.capture(),
                org.mockito.ArgumentMatchers.eq("prepare-v1"));
        assertThat(command.getValue().manifestSchemaVersion()).isEqualTo(1);
        assertThat(command.getValue().backupCompleteness()).isEqualTo("COMPLETE");
        assertThat(command.getValue().relationshipStateHash()).isNull();
        assertThat(command.getValue().relationGaps()).isEmpty();
    }
}
