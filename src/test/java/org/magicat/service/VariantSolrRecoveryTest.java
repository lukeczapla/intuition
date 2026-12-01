package org.magicat.service;

import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrException;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.magicat.model.FullText;
import org.magicat.model.Variant;
import org.magicat.repository.FullTextRepository;
import org.magicat.repository.ArticleRepository;
import org.magicat.repository.ProjectListRepository;
import org.magicat.repository.TargetRepository;
import org.magicat.util.SolrClientTool;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VariantSolrRecoveryTest {
    @Test
    void duplicateLookupReturnsNewestVersionWithoutWriting() throws Exception {
        SolrClientTool client = mock(SolrClientTool.class);
        SolrServiceImpl service = new SolrServiceImpl(client, null, null);
        SolrDocumentList matches = new SolrDocumentList();
        for (long version : List.of(8L, 11L, 2L)) {
            SolrDocument document = new SolrDocument();
            document.setField("_version_", version);
            matches.add(document);
        }
        String query = "-pmid_supporting:* AND pmid:\"123\"";
        when(client.find("knowledge", query)).thenReturn(matches);
        assertSame(matches.get(1), service.findArticle("123"));
        verify(client).setCollection("knowledge");
        verify(client).find("knowledge", query);
        verifyNoMoreInteractions(client);
    }

    @Test
    void unindexedSupplementUsesStoredTextWithoutACommitOrReload() throws Exception {
        SolrClientTool client = mock(SolrClientTool.class);
        FullTextRepository fullTexts = mock(FullTextRepository.class);
        SolrServiceImpl service = new SolrServiceImpl(client, null, fullTexts);
        String query = "pmid_supporting:\"123S1\"";
        when(client.find("knowledge", query)).thenReturn(new SolrDocumentList());
        FullText supplement = new FullText();
        supplement.setTextEntry("Supplementary data");
        when(fullTexts.findFullTextFor("123S1")).thenReturn(supplement);
        assertEquals("Supplementary data", service.getArticleText("123S1"));
        verify(client).setCollection("knowledge");
        verify(client).find("knowledge", query);
        verifyNoMoreInteractions(client);
    }

    @Test
    void batchFinishesOtherVariantBeforeRetryingTheFailedOne() throws Exception {
        SolrService solr = mock(SolrService.class);
        when(solr.getSolrClientTool()).thenReturn(mock(SolrClientTool.class));
        when(solr.searchSolr(anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new SolrService.SearchResult(new SolrDocumentList(), List.of(), List.of()));
        VariantService scoring = mock(VariantService.class);
        MongoTemplate mongo = mock(MongoTemplate.class);
        AnalyticsService service = new AnalyticsServiceImpl(mock(ArticleRepository.class), null,
                mock(TargetRepository.class), solr, null, null, mock(ProjectListRepository.class), scoring, mongo);
        Variant first = variant("KRAS");
        Variant second = variant("NRAS");
        Variant reloaded = variant("KRAS");
        reloaded.setId(first.getId());
        when(mongo.findById(first.getId(), Variant.class)).thenReturn(reloaded);
        doThrow(new SolrException(SolrException.ErrorCode.SERVER_ERROR, "Unavailable")).when(scoring).rescoreArticles(same(first));
        byte[] bytes = service.processVariants(List.of(first, second));
        var order = inOrder(scoring);
        order.verify(scoring).rescoreArticles(same(first));
        order.verify(scoring).rescoreArticles(same(second));
        order.verify(scoring).rescoreArticles(same(reloaded));
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            assertEquals(3, workbook.getSheetAt(0).getPhysicalNumberOfRows());
        }

        Variant persistent = variant("BRAF");
        when(mongo.findById(persistent.getId(), Variant.class)).thenAnswer(call -> {
            Variant fresh = variant("BRAF");
            fresh.setId(persistent.getId());
            return fresh;
        });
        doThrow(new SolrException(SolrException.ErrorCode.SERVER_ERROR, "Unavailable"))
                .when(scoring).rescoreArticles(argThat((Variant v) -> "BRAF".equals(v.getGene())));
        var failure = assertThrows(IllegalStateException.class, () -> service.processVariants(List.of(persistent)));
        assertTrue(failure.getMessage().contains(persistent.getDescriptor()));
    }

    private static Variant variant(String gene) {
        Variant variant = new Variant();
        variant.setId(new ObjectId());
        variant.setGene(gene);
        variant.setMutation("G12D");
        variant.setDescriptor(gene + ":G12D::");
        return variant;
    }
}
