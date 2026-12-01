package org.magicat.controller;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.joda.time.DateTime;
import org.junit.jupiter.api.Test;
import org.magicat.config.ScheduledTasks;
import org.magicat.model.*;
import org.magicat.repository.*;
import org.magicat.service.*;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkflowReliabilityTest {
    @Test
    void checkpointSurvivesSolrFailureAndRetriesSamePage() {
        ArticleRepository articles = mock(ArticleRepository.class);
        when(articles.count()).thenReturn(150001L);
        GlobalTimestampRepository timestamps = mock(GlobalTimestampRepository.class);
        SolrService solr = mock(SolrService.class);
        doThrow(new IllegalStateException("offline")).doNothing().when(solr).updateSolrArticles(2, 50000);
        ScheduledTasks scheduler = new ScheduledTasks(null, mock(ArticleService.class), articles, timestamps, solr);
        GlobalTimestamp checkpoint = new GlobalTimestamp();
        checkpoint.setNotes("100001 articles");
        DateTime due = DateTime.now().minusHours(1);
        checkpoint.setAfter(due);
        assertThrows(IllegalStateException.class, () -> scheduler.refreshArticles(checkpoint));
        assertEquals(due, checkpoint.getAfter());
        assertEquals("100001 articles", checkpoint.getNotes());
        verifyNoInteractions(timestamps);
        scheduler.refreshArticles(checkpoint);
        verify(solr, times(2)).updateSolrArticles(2, 50000);
        verify(timestamps).save(checkpoint);
        assertTrue(checkpoint.getAfter().isAfter(DateTime.now().plusDays(2)));
    }

    @Test
    void storedModelNameMatchesByValueOnlyAfterIndexing() {
        FullText text = new FullText();
        text.setEmbeddingModel(new String("model"));
        assertFalse(text.indexedWith("model"));
        text.setIndexedChroma(true);
        assertTrue(text.indexedWith("model"));
        assertFalse(text.indexedWith("other"));
    }

    @Test
    void indexMarkerFollowsSuccessfulChromaWriteAndRetryReusesChunkIds() {
        MongoTemplate mongo = mock(MongoTemplate.class);
        VariantController controller = new VariantController(null, null, null, null, mongo, null, null, null, null);
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embedAll(anyList())).thenReturn(Response.from(List.of(Embedding.from(new float[]{1}))));
        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        doThrow(new IllegalStateException("offline")).doNothing().when(store).addAll(anyList(), anyList(), anyList());
        assertThrows(IllegalStateException.class, () -> controller.indexArticle("123", "Article.", "model", model, store));
        verifyNoInteractions(mongo);
        controller.indexArticle("123", "Article.", "model", model, store);
        verify(store, times(2)).addAll(eq(List.of("model:123:0")), anyList(), anyList());
        verify(mongo).updateFirst(any(), any(), eq(FullText.class));
    }

    @Test
    void workerDistinguishesFailureCompletionAndAcknowledgedCancellation() throws Exception {
        User user = new User();
        UserRepository users = mock(UserRepository.class);
        when(users.findByEmailAddress("test")).thenReturn(user);
        AnalyticsService analytics = mock(AnalyticsService.class);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(analytics.processVariants(anyList(), any())).thenThrow(new IllegalStateException("failure"))
                .thenReturn(new byte[]{1}).thenAnswer(call -> {
                    started.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                    BooleanSupplier cancelled = call.getArgument(1);
                    if (cancelled.getAsBoolean()) throw new CancellationException();
                    return new byte[]{1};
                });
        VariantController controller = new VariantController(mock(VariantRepository.class), null, null, null,
                null, null, analytics, users, null);
        ArticleController status = new ArticleController(null, null, null, null, null, analytics, null, users, null, null, null);
        try {
            for (String outcome : List.of("failed-", "done-", "cancelled-")) {
                String id = controller.runVariants("key", () -> "test").getBody();
                if (outcome.equals("cancelled-")) {
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    controller.stopJob(id, () -> "test");
                    assertEquals(id, status.checkStatus(id, () -> "test"));
                    release.countDown();
                }
                String result;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                do {
                    result = status.checkStatus(id, () -> "test");
                    if (!id.equals(result)) break;
                    Thread.sleep(10);
                } while (System.nanoTime() < deadline);
                assertEquals(outcome + id.substring("vrunning-".length()), result);
            }
        } finally {
            release.countDown();
            ArticleController.getUserCache().remove(user);
        }
    }
}
