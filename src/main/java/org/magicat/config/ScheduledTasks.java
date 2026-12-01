package org.magicat.config;

import org.joda.time.DateTime;
import org.magicat.model.GlobalTimestamp;
import org.magicat.repository.ArticleRepository;
import org.magicat.repository.GlobalTimestampRepository;
import org.magicat.service.ArticleService;
import org.magicat.service.MapService;
import org.magicat.service.SolrService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class ScheduledTasks {

    private final static Logger log = LoggerFactory.getLogger(ScheduledTasks.class);

    public static boolean updateArticles = true;
    private static int count = -1;

    private final MapService mapService;
    private final ArticleService articleService;
    private final ArticleRepository articleRepository;
    private final GlobalTimestampRepository globalTimestampRepository;
    private final SolrService solrService;

    @Autowired
    public ScheduledTasks(MapService mapService, ArticleService articleService, ArticleRepository articleRepository, GlobalTimestampRepository globalTimestampRepository, SolrService solrService) {
        this.mapService = mapService;
        this.articleService = articleService;
        this.articleRepository = articleRepository;
        this.globalTimestampRepository = globalTimestampRepository;
        this.solrService = solrService;
    }

    private final Counter counter = new Counter();

    @Scheduled(fixedDelay = 1000*3600L)
    public void reportCurrentTime() {
        log.info("The time is now {}", DateTime.now());
    }
/*
    @Scheduled(fixedDelay = 100*3600L)
    public void indexArticles() {
        Optional<GlobalTimestamp> ogt = globalTimestampRepository.findById("maps");
        if (ogt.isPresent() && ogt.get().getAfter().isBeforeNow()) {
            log.info("{} - Time to make the donuts!", DateTime.now());
            new Thread(() -> counter.x = mapService.updateMapsAll(counter.x)).start();
        }
    }
*/

    @Scheduled(fixedDelay = 3 * 3600_000L)
    public synchronized void checkArticles() {
        count++;
        if (!updateArticles || count == 0) return;
        globalTimestampRepository.findById("articles")
                .filter(timestamp -> timestamp.getAfter().isBeforeNow())
                .ifPresent(this::refreshArticles);
    }

    public synchronized void refreshArticles(GlobalTimestamp checkpoint) {
        final int pageSize = 50000;
        long before = articleRepository.count();
        if (checkpoint.getNotes() == null) {
            checkpoint.setNotes(before + " articles before update");
            globalTimestampRepository.save(checkpoint);
        }
        int firstPage = Math.toIntExact(Long.parseLong(checkpoint.getNotes().split(" ")[0]) / pageSize);
        articleService.updateArticlesPubmedRecent();
        long after = articleRepository.count();
        articleService.updateCitations(firstPage, pageSize);
        articleService.addCitationRecords(firstPage, pageSize);
        solrService.updateSolrArticles(firstPage, pageSize);
        checkpoint.setNotes(after + " articles now in system, added " + (after - before));
        checkpoint.setAfter(DateTime.now().plusDays(3));
        globalTimestampRepository.save(checkpoint);
    }

    static class Counter {
        public int x;

        public Counter() {
            x = 0;
        }
    }

}
