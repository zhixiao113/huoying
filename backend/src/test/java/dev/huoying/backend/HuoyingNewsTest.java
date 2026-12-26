package dev.huoying.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class HuoyingNewsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final HuoyingNews provider = new HuoyingNews(mapper);

    private JsonNode page(String articles) throws IOException {
        return mapper.readTree("{\"status\":0,\"msg\":{\"result\":[" + articles + "]}}");
    }

    private String row(String id, String title) {
        return """
                {"iNewsId":"%s","sTitle":"%s","sCreated":"2025-04-02 08:31:29"}
                """.formatted(id, title);
    }

    @Test
    void mergesOfficialListsAndKeepsAnnouncementsDistinctFromActivityHints() throws Exception {
        String first = row("30", "更新公告");
        var batch = provider.readPages(tag -> tag == 18812 ? page(first) :
                page(first + "," + row("31", "福利活动") + "," + row("32", "赛事结果")));
        assertTrue(batch.complete());
        var result = batch.items();
        assertEquals(2, result.size());
        assertTrue(result.get(0).announcement());
        assertFalse(result.get(0).activityHint());
        assertEquals(Instant.parse("2025-04-02T00:31:29Z"), result.get(0).publishedAt());
        assertEquals("https://hyrz.qq.com/web202003/newsDetails.html?aid=30&pageType=0",
                result.get(0).url().toString());
        assertFalse(result.get(1).announcement());
        assertTrue(result.get(1).activityHint());
    }

    @Test
    void keepsValidNoticesWhenLatestFailsOrRowsAreMalformed() throws Exception {
        var batch = provider.readPages(tag -> {
            if (tag == 18807) throw new IOException("503");
            return page(row("1&foo", "公告") + "," + row("12", "公告").replace("04-02", "02-30")
                    + "," + row("13", "有效公告"));
        });
        assertFalse(batch.complete());
        assertEquals(1, batch.items().size());
        assertEquals("13", batch.items().get(0).id());
        assertThrows(IOException.class, () -> provider.readPages(tag -> mapper.readTree("{\"status\":-1}")));
        assertThrows(IOException.class, () -> provider.readPages(tag -> page("")));
    }
}
