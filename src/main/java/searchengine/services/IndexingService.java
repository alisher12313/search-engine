package searchengine.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import searchengine.config.SiteConfig;
import searchengine.config.SitesList;
import searchengine.model.*;
import searchengine.model.enumeration.Status;
import searchengine.repository.*;

import javax.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Service
@RequiredArgsConstructor
@Slf4j
public class IndexingService {

    private final SiteRepository siteRepository;
    private final PageRepository pageRepository;
    private final IndexRepository indexRepository;
    private final LemmaRepository lemmaRepository;
    private final LemmaService lemmaService;
    private final SitesList list;
    private final AtomicBoolean indexingInProgress = new AtomicBoolean(false);
    private final AtomicBoolean stopRequest = new AtomicBoolean(false);

    private AtomicInteger sitesLeft;
    private ExecutorService executorService;

    public Map<String, Object> startIndexing() {
        log.info("Start indexing");

        if (!indexingInProgress.compareAndSet(false, true)) {
            log.warn("Indexing already running");
            return Map.of(
                    "result", false,
                    "error", "Индексация уже запущена"
            );
        }

        stopRequest.set(false);
        executorService = null;

        clearSiteData();

        List<SiteConfig> siteConfigs = list.getSites();
        log.info("Loaded {} sites from configuration", siteConfigs.size());

        if (siteConfigs.isEmpty()) {
            indexingInProgress.set(false);
            return Map.of(
                    "result", false,
                    "error", "Список сайтов в конфигурации пуст"
            );
        }

        sitesLeft = new AtomicInteger(siteConfigs.size());
        executorService = Executors.newFixedThreadPool(2);

        for (SiteConfig siteConfig : siteConfigs) {
            executorService.submit(() -> {
                try {
                    reindexSite(siteConfig);
                } finally {
                    int left = sitesLeft.decrementAndGet();
                    if (left == 0) {
                        log.info("All sites done, indexingInProgress = false");
                        indexingInProgress.set(false);
                    }
                }
            });
        }
        executorService.shutdown();

        log.info("Indexing started async");
        return Map.of("result", true);
    }

    public Map<String, Object> stopIndexing() {
        log.info("Stop indexing");

        if (!indexingInProgress.get()) {
            log.warn("Indexing is not running");

            return Map.of(
                    "result", false,
                    "error", "Индексация не запущена"
            );
        }

        stopRequest.set(true);
        indexingInProgress.set(false);

        if (executorService != null && !executorService.isTerminated()) {
            executorService.shutdownNow();
        }

        List<Site> indexingSites = siteRepository.findAllByStatus(Status.INDEXING);
        for (Site site : indexingSites) {
            site.setStatus(Status.FAILED);
            site.setStatusTime(LocalDateTime.now());
            site.setLastError("Индексация остановлена пользователем");
        }

        siteRepository.saveAll(indexingSites);

        log.info("Indexing was stopped by user");

        return Map.of("result", true);
    }

    @Transactional
    public void reindexSite(SiteConfig siteConfig) {
        String root = normalizeRoot(siteConfig.getUrl());
        log.info("[{}] Creating new Site entity", root);

        Site site = new Site();
        site.setUrl(root);
        site.setName(siteConfig.getName());
        site.setStatus(Status.INDEXING);
        site.setStatusTime(LocalDateTime.now());
        site.setLastError(null);

        site = siteRepository.save(site);
        log.info("[{}] Site saved with id={}, status={}", site.getUrl(), site.getId(), site.getStatus());

        try {
            Set<String> visited = ConcurrentHashMap.newKeySet();

            ForkJoinPool pool = new ForkJoinPool(4);
            pool.invoke(new PageTask(
                    site,
                    root,
                    root,
                    visited,
                    pageRepository,
                    siteRepository,
                    stopRequest,
                    lemmaService,
                    lemmaRepository,
                    indexRepository
            ));
            pool.shutdown();

            if (stopRequest.get()) {
                site.setStatus(Status.FAILED);
                site.setStatusTime(LocalDateTime.now());
                site.setLastError("Индексация остановлена пользователем");
            } else {
                site.setStatus(Status.INDEXED);
                site.setStatusTime(LocalDateTime.now());
                site.setLastError(null);
                log.info("[{}] Crawling finished, status=INDEXED", site.getUrl());
            }
        } catch (Exception e) {
            site.setStatus(Status.FAILED);
            site.setStatusTime(LocalDateTime.now());
            site.setLastError(e.getMessage());
            log.error("[{}] Crawling FAILED: {}", site.getUrl(), e.getMessage(), e);
        }

        siteRepository.save(site);
    }

    @Transactional
    public Map<String, Object> indexPage(String pageUrl) {
        log.info("Index single page: {}", pageUrl);

        SiteConfig siteConfig = findSiteConfigForUrl(pageUrl);
        if (siteConfig == null) {
            return Map.of(
                    "result", false,
                    "error", "Данная страница находится за пределами сайтов, указанных в конфигурационном файле"
            );
        }

        String siteRoot = normalizeRoot(siteConfig.getUrl());
        String path = UrlUtils.getPathFromUrl(pageUrl, siteRoot);

        try {
            Site site = siteRepository.findByUrl(siteRoot).orElseGet(() -> {
                Site s = new Site();
                s.setUrl(siteRoot);
                s.setName(siteConfig.getName());
                s.setStatus(Status.INDEXING);
                s.setStatusTime(LocalDateTime.now());
                s.setLastError(null);
                return siteRepository.save(s);
            });

            Page oldPage = pageRepository.findByPathAndSite(path, site).orElse(null);
            if (oldPage != null) {
                removePageFromIndex(oldPage);
                pageRepository.delete(oldPage);
            }

            Connection.Response response = Jsoup.connect(pageUrl)
                    .userAgent("HeliontSearchBot")
                    .referrer("http://www.google.com")
                    .ignoreHttpErrors(true)
                    .timeout(10000)
                    .execute();

            int statusCode = response.statusCode();

            if (statusCode >= 400) {
                log.warn("Page {} returned HTTP code {}, skipping indexing", pageUrl, statusCode);

                Page errorPage = new Page();
                errorPage.setSite(site);
                errorPage.setPath(path);
                errorPage.setCode(statusCode);
                errorPage.setContent("");
                pageRepository.save(errorPage);

                return Map.of(
                        "result", false,
                        "error", "Страница вернула ошибочный HTTP код: " + statusCode
                );
            }

            Document document = response.parse();
            String html = document.outerHtml();

            Page page = new Page();
            page.setSite(site);
            page.setPath(path);
            page.setCode(statusCode);
            page.setContent(html);
            page = pageRepository.save(page);

            site.setStatus(Status.INDEXING);
            site.setStatusTime(LocalDateTime.now());
            siteRepository.save(site);

            String text = lemmaService.clearHtml(html);
            Map<String, Integer> lemmaCounts = lemmaService.getLemma(text);

            saveLemmasAndIndex(site, page, lemmaCounts);

            site.setStatus(Status.INDEXED);
            site.setStatusTime(LocalDateTime.now());
            siteRepository.save(site);

            return Map.of("result", true);

        } catch (Exception e) {
            log.error("Error while indexing page {}: {}", pageUrl, e.getMessage(), e);
            return Map.of(
                    "result", false,
                    "error", "Ошибка при индексации страницы: " + e.getMessage()
            );
        }
    }

    private SiteConfig findSiteConfigForUrl(String pageUrl) {
        return list.getSites().stream()
                .filter(cfg -> pageUrl.startsWith(normalizeRoot(cfg.getUrl())))
                .findFirst()
                .orElse(null);
    }

    private String normalizeRoot(String url) {
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }

    private void removePageFromIndex(Page page) {
        List<SearchIndex> searchIndices = indexRepository.findAllByPage(page);
        for (SearchIndex idx : searchIndices) {
            Lemma lemma = idx.getLemma();
            lemma.setFrequency(Math.max(0, lemma.getFrequency() - 1));
            lemmaRepository.save(lemma);
        }
        indexRepository.deleteAll(searchIndices);
    }

    private void saveLemmasAndIndex(Site site, Page page, Map<String, Integer> lemmaCounts) {
        for (Map.Entry<String, Integer> entry : lemmaCounts.entrySet()) {
            String lemmaStr = entry.getKey();
            int countInPage = entry.getValue();

            var ref = new Object() {
                Lemma lemma;
            };
            while (true) {
                try {
                    ref.lemma = lemmaRepository.findBySiteAndLemma(site, lemmaStr)
                            .orElseGet(() -> {
                                Lemma l = new Lemma();
                                l.setSite(site);
                                l.setLemma(lemmaStr);
                                l.setFrequency(0);
                                return l;
                            });

                    ref.lemma.setFrequency(ref.lemma.getFrequency() + 1);
                    ref.lemma = lemmaRepository.save(ref.lemma);
                    break;
                } catch (DataIntegrityViolationException ex) {
                    ref.lemma = lemmaRepository.findBySiteAndLemma(site, lemmaStr)
                            .orElseThrow();

                    break;
                }
            }

            SearchIndex idx = indexRepository
                    .findByPageAndLemma(page, ref.lemma)
                    .orElseGet(() -> {
                        SearchIndex si = new SearchIndex();
                        si.setPage(page);
                        si.setLemma(ref.lemma);
                        return si;
                    });

            idx.setRank(countInPage);
            indexRepository.save(idx);
        }
    }

    public void clearSiteData(){
        indexRepository.deleteAll();
        lemmaRepository.deleteAll();
        pageRepository.deleteAll();
        siteRepository.deleteAll();
    }

    public boolean isIndexingInProgress() {
        return indexingInProgress.get();
    }
}
