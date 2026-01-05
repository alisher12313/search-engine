package searchengine.services;

import lombok.RequiredArgsConstructor;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.dao.DataIntegrityViolationException;
import searchengine.model.SearchIndex;
import searchengine.model.Lemma;
import searchengine.model.Page;
import searchengine.model.Site;
import searchengine.repository.PageRepository;
import searchengine.repository.SiteRepository;
import searchengine.repository.IndexRepository;
import searchengine.repository.LemmaRepository;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.atomic.AtomicBoolean;

import static searchengine.services.UrlUtils.BINARY_EXT;

@RequiredArgsConstructor
public class PageTask extends RecursiveAction {
    private final Site site;
    private final String url;
    private final String root;
    private final Set<String> visited;
    private final PageRepository pageRepository;
    private final SiteRepository siteRepository;

    private final AtomicBoolean stopRequested;

    private final LemmaService lemmaService;
    private final LemmaRepository lemmaRepository;
    private final IndexRepository indexRepository;

    private static final String USER_AGENT = "HeliontSearchBot";
    private static final String REFERRER = "http://www.google.com";

    @Override
    protected void compute() {

        if (stopRequested.get()) {
            return;
        }

        if (!visited.add(url)) {
            return;
        }

        if (BINARY_EXT.matcher(url).matches()) {
            return;
        }

        try {
            Thread.sleep(1000);

            Connection.Response response = Jsoup.connect(url)
                    .userAgent(USER_AGENT)
                    .referrer(REFERRER)
                    .ignoreHttpErrors(true)
                    .timeout(10000)
                    .execute();

            int statusCode = response.statusCode();
            Document document = response.parse();
            String html = document.outerHtml();

            Page page = savePage(site, url, root, statusCode, html);
            if (page != null && statusCode < 400) {
                String text = lemmaService.clearHtml(html);
                Map<String, Integer> lemmaCounts = lemmaService.getLemma(text);
                saveLemmasAndIndex(site, page, lemmaCounts);
            }

            site.setStatusTime(LocalDateTime.now());
            siteRepository.save(site);

            if (stopRequested.get()) {
                return;
            }

            Elements elements = document.select("a[href]");
            List<PageTask> subtasks = new ArrayList<>();

            for (Element element : elements) {
                if (stopRequested.get()) {
                    break;
                }

                String chUrl = element.attr("abs:href");
                chUrl = normalizeUrl(chUrl);

                if (chUrl.isEmpty()) {
                    continue;
                }

                if (!chUrl.startsWith(root)) {
                    continue;
                }

                String path = UrlUtils.getPathFromUrl(chUrl, root);

                if (pageRepository.existsByPathAndSite(path, site)) {
                    continue;
                }

                PageTask task = new PageTask(
                        site,
                        chUrl,
                        root,
                        visited,
                        pageRepository,
                        siteRepository,
                        stopRequested,
                        lemmaService,
                        lemmaRepository,
                        indexRepository
                );
                subtasks.add(task);
            }

            invokeAll(subtasks);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Thread interrupted: " + url, e);
        } catch (IOException e) {
            throw new RuntimeException("IO error on url: " + url, e);
        }
    }

    private Page savePage(Site site, String url, String root, int statusCode, String html) {
        String path = UrlUtils.getPathFromUrl(url, root);

        if (pageRepository.existsByPathAndSite(path, site)) {
            return null;
        }

        Page page = new Page();
        page.setSite(site);
        page.setPath(path);
        page.setCode(statusCode);
        page.setContent(html);

        return pageRepository.save(page);
    }

    private String normalizeUrl(String url) {
        if (url == null) {
            return "";
        }
        int sharp = url.indexOf('#');
        if (sharp != -1) {
            url = url.substring(0, sharp);
        }
        if (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url.trim();
    }

    void saveLemmasAndIndex(Site site, Page page, Map<String, Integer> lemmaCounts) {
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
}


