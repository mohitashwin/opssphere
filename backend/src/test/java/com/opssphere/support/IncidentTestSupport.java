package com.opssphere.support;

import com.jayway.jsonpath.JsonPath;
import com.opssphere.incident.IncidentPriority;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared helpers for incident lifecycle/query tests (Phase 4). */
public final class IncidentTestSupport {

    private IncidentTestSupport() {
    }

    public static final String BEARER_PREFIX = "Bearer ";

    public record IncidentView(long id, String ticket, String status, long version) {
    }

    public static String bearer(String accessToken) {
        return BEARER_PREFIX + accessToken;
    }

    public static long categoryIdByName(MockMvc mockMvc, String accessToken, String name)
            throws Exception {
        MvcResult result = mockMvc.perform(get("/api/categories")
                        .header("Authorization", bearer(accessToken)))
                .andExpect(status().isOk())
                .andReturn();
        List<String> names = JsonPath.read(result.getResponse().getContentAsString(), "$[*].name");
        List<?> ids = JsonPath.read(result.getResponse().getContentAsString(), "$[*].id");
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).equals(name)) {
                return ((Number) ids.get(i)).longValue();
            }
        }
        throw new IllegalStateException("Category not found: " + name);
    }

    public static IncidentView create(
            MockMvc mockMvc,
            String accessToken,
            String title,
            IncidentPriority priority,
            long categoryId) throws Exception {
        String body = "{\"title\":\"" + escape(title)
                + "\",\"description\":\"Automated test incident\","
                + "\"priority\":\"" + priority + "\","
                + "\"categoryId\":" + categoryId + "}";
        MvcResult result = mockMvc.perform(post("/api/incidents")
                        .header("Authorization", bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticketNumber").isNotEmpty())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn();
        return view(result);
    }

    /** Fetches an incident detail view (named fetch to avoid clashing with the static get import). */
    public static IncidentView fetch(
            MockMvc mockMvc, String accessToken, String ticket) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/incidents/" + ticket)
                        .header("Authorization", bearer(accessToken)))
                .andExpect(status().isOk())
                .andReturn();
        return view(result);
    }

    public static String transitionBody(String to, Long assigneeId, String resolutionNote,
            Long expectedVersion) {
        StringBuilder body = new StringBuilder("{\"to\":\"" + to + "\"");
        if (assigneeId != null) {
            body.append(",\"assigneeId\":").append(assigneeId);
        }
        if (resolutionNote != null) {
            body.append(",\"resolutionNote\":\"").append(escape(resolutionNote)).append("\"");
        }
        if (expectedVersion != null) {
            body.append(",\"expectedVersion\":").append(expectedVersion);
        }
        return body.append("}").toString();
    }

    /** Performs a transition and asserts success, returning the fresh view. */
    public static IncidentView transition(
            MockMvc mockMvc, String accessToken, String ticket,
            String to, Long assigneeId, String resolutionNote, Long expectedVersion)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transitionBody(to, assigneeId, resolutionNote, expectedVersion)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(to))
                .andReturn();
        return view(result);
    }

    public static IncidentView view(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString();
        Number id = JsonPath.read(json, "$.id");
        Number version = JsonPath.read(json, "$.version");
        String ticket = JsonPath.read(json, "$.ticketNumber");
        String status = JsonPath.read(json, "$.status");
        return new IncidentView(id.longValue(), ticket, status, version.longValue());
    }

    /** Tracks tickets so tests can delete their incidents (children cascade). */
    public static final class TicketLog {
        private final List<String> tickets = new ArrayList<>();

        public void add(String ticket) {
            tickets.add(ticket);
        }

        public void add(IncidentView view) {
            tickets.add(view.ticket());
        }

        public List<String> all() {
            return tickets;
        }
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
