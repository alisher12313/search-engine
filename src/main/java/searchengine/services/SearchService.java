package searchengine.services;

import lombok.RequiredArgsConstructor;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;
import searchengine.dto.SearchResultItem;
import searchengine.model.Lemma;
import searchengine.model.Page;
import searchengine.model.SearchIndex;
import searchengine.model.Site;
import searchengine.model.enumeration.Status;
import searchengine.repository.IndexRepository;
import searchengine.repository.LemmaRepository;
import searchengine.repository.PageRepository;
import searchengine.repository.SiteRepository;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SearchService {

    private final LemmaService lemmaService;
    private final LemmaRepository lemmaRepository;
    private final PageRepository pageRepository;
    private final SiteRepository siteRepository;
    private final IndexRepository indexRepository;

    private static final double MAX_FREQUENCY = 0.8;

    public Map<String, Object> search(String query, String site, int offset, int limit) {
        if (query == null || query.isBlank()) {
            return Map.of("result", false, "error", "Поисковый запрос пуст");
        }

        Set<String> lemmas = lemmaService.getLemma(query).keySet();
        if (lemmas.isEmpty()) {
            return Map.of("result", false, "error", "Запрос не содержит значимых слов");
        }

        List<Site> sites;

        if (site != null && !site.isBlank()) {
            site = site.endsWith("/") ? site.substring(0, site.length() - 1) : site;
            Site found = siteRepository.findByUrl(site).orElse(null);
            if (found == null || found.getStatus() != Status.INDEXED) {
                return Map.of("result", false,
                        "error", "Указанный сайт не проиндексирован");
            }
            sites = List.of(found);
        } else {
            sites = siteRepository.findAllByStatus(Status.INDEXED);
            if (sites.isEmpty()) {
                return Map.of("result", false,
                        "error", "Нет проиндексированных сайтов");
            }
        }

        List<SearchResultItem> allResults = new ArrayList<>();

        for (Site s : sites) {

            long totalPages = pageRepository.countBySite(s);
            if (totalPages == 0) continue;

            List<Lemma> lemmaObjects = new ArrayList<>();

            for (String l : lemmas) {
                Lemma lemma = lemmaRepository.findBySiteAndLemma(s, l).orElse(null);
                if (lemma != null) {
                    double ratio = (double) lemma.getFrequency() / totalPages;

                    if (totalPages < 50 || ratio <= MAX_FREQUENCY) {
                        lemmaObjects.add(lemma);
                    }
                }
            }

            if (lemmaObjects.isEmpty()) continue;

            lemmaObjects.sort(Comparator.comparingInt(Lemma::getFrequency));
            List<Page> pages = findPagesByLemmas(s, lemmaObjects);

            if (pages.isEmpty()) continue;
            List<SearchResultItem> siteResults =
                    calculateRelevance(pages, lemmaObjects, query);

            allResults.addAll(siteResults);
        }

        allResults.sort((a, b) -> Double.compare(b.getRelevance(), a.getRelevance()));

        int count = allResults.size();

        List<SearchResultItem> pageSlice = allResults
                .stream()
                .skip(offset)
                .limit(limit)
                .toList();

        return Map.of(
                "result", true,
                "count", count,
                "data", pageSlice
        );
    }

    private List<Page> findPagesByLemmas(Site site, List<Lemma> lemmas) {
        Lemma first = lemmas.get(0);

        List<SearchIndex> firstIndexes = indexRepository.findAllByLemmaAndSite(first, site);
        if (firstIndexes.isEmpty()) return List.of();

        Set<Page> pages = firstIndexes
                .stream()
                .map(SearchIndex::getPage)
                .collect(Collectors.toSet());

        for (int i = 1; i < lemmas.size(); i++) {
            Lemma l = lemmas.get(i);

            List<SearchIndex> idx = indexRepository.findAllByLemmaAndSite(l, site);

            Set<Page> nextPages = idx.stream()
                    .map(SearchIndex::getPage)
                    .collect(Collectors.toSet());

            pages.retainAll(nextPages);

            if (pages.isEmpty()) break;
        }
        return new ArrayList<>(pages);
    }

    private List<SearchResultItem> calculateRelevance(
            List<Page> pages,
            List<Lemma> lemmas,
            String query
    ) {
        Map<Page, Double> absRelevance = new HashMap<>();

        double max = 0;

        for (Page p : pages) {
            double sum = 0;

            for (Lemma lemma : lemmas) {
                SearchIndex idx = indexRepository
                        .findByPageAndLemma(p, lemma)
                        .orElse(null);

                if (idx != null) {
                    sum += idx.getRank();
                }
            }
            absRelevance.put(p, sum);
            max = Math.max(max, sum);
        }

        double maxFinal = max;

        return absRelevance.entrySet().stream()
                .map(e -> {
                    Page page = e.getKey();
                    double abs = e.getValue();
                    double rel = (maxFinal <= 0) ? 0 : (abs / maxFinal);

                    return new SearchResultItem(
                            page.getSite().getUrl(),
                            page.getSite().getName(),
                            page.getPath(),
                            extractTitle(page.getContent()),
                            buildSnippet(page.getContent(), query),
                            rel
                    );

                })
                .toList();
    }

    private String extractTitle(String html) {
        if (html == null || html.isBlank()) {
            return "Без названия";
        }

        try {
            Document doc = Jsoup.parse(html);

            String title = doc.title();
            if (title != null && !title.isBlank()) {
                return title.trim();
            }

            Elements h1 = doc.select("h1");
            if (!h1.isEmpty()) {
                String h1Text = h1.first().text();
                if (h1Text != null && !h1Text.isBlank()) {
                    return h1Text.trim();
                }
            }

            Elements h2 = doc.select("h2");
            if (!h2.isEmpty()) {
                String h2Text = h2.first().text();
                if (h2Text != null && !h2Text.isBlank()) {
                    return h2Text.trim();
                }
            }

            return "Без названия";

        } catch (Exception e) {
            return "Без названия";
        }
    }

    private String buildSnippet(String html, String query) {
        if (html == null || html.isBlank()) {
            return "";
        }

        String text;
        try {
            Document doc = Jsoup.parse(html);
            if (doc.body() == null) {
                text = doc.text();
            } else {
                text = doc.body().text();
            }
        } catch (Exception e) {
            text = html;
        }

        if (text.isBlank()) {
            return "";
        }

        String[] queryWords = query.split("\\s+");
        if (queryWords.length == 0) {
            return text.substring(0, Math.min(200, text.length()));
        }

        int bestPos = -1;

        String lowerText = text.toLowerCase();

        for (String w : queryWords) {
            if (w.isBlank()) continue;

            String lw = w.toLowerCase();
            int pos = lowerText.indexOf(lw);
            if (pos != -1 && (bestPos == -1 || pos < bestPos)) {
                bestPos = pos;
            }
        }

        if (bestPos == -1) {
            String cut = text.substring(0, Math.min(200, text.length())).trim();
            return cut + (text.length() > 200 ? "..." : "");
        }

        int SNIPPET_HALF = 80;
        int start = Math.max(0, bestPos - SNIPPET_HALF);
        int end = Math.min(text.length(), bestPos + SNIPPET_HALF);

        String snippet = text.substring(start, end).trim();

        if (start > 0) {
            snippet = "..." + snippet;
        }
        if (end < text.length()) {
            snippet = snippet + "...";
        }

        for (String w : queryWords) {
            if (w.isBlank()) continue;

            String escaped = Pattern.quote(w);
            Pattern p = Pattern.compile("(?i)" + escaped);
            Matcher m = p.matcher(snippet);

            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                m.appendReplacement(sb, "<b>" + Matcher.quoteReplacement(m.group()) + "</b>");
            }
            m.appendTail(sb);
            snippet = sb.toString();
        }

        return snippet;
    }

}

