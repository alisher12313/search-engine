package searchengine.services;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import searchengine.dto.statistics.DetailedStatisticsItem;
import searchengine.dto.statistics.StatisticsData;
import searchengine.dto.statistics.StatisticsResponse;
import searchengine.dto.statistics.TotalStatistics;
import searchengine.model.Site;
import searchengine.model.enumeration.Status;
import searchengine.repository.LemmaRepository;
import searchengine.repository.PageRepository;
import searchengine.repository.SiteRepository;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class StatisticsServiceImpl implements StatisticsService {

    private final SiteRepository siteRepository;
    private final PageRepository pageRepository;
    private final LemmaRepository lemmaRepository;
    private final IndexingService indexingService;

    @Override
    public StatisticsResponse getStatistics() {
        TotalStatistics total = new TotalStatistics();

        List<Site> sites = siteRepository.findAll();

        total.setSites(sites.size());
        total.setPages((int) pageRepository.count());
        total.setLemmas((int) lemmaRepository.count());

        boolean isIndexing = indexingService.isIndexingInProgress() ||
                sites.stream().anyMatch(site -> site.getStatus() == Status.INDEXING);
        total.setIndexing(isIndexing);


        List<DetailedStatisticsItem> detailed = new ArrayList<>();

        for (Site site : sites) {
            DetailedStatisticsItem item = new DetailedStatisticsItem();

            item.setName(site.getName());
            item.setUrl(site.getUrl());
            item.setStatus(site.getStatus().name());
            item.setError(site.getLastError());

            if (site.getStatusTime() != null) {
                long statusTimeMillis = site.getStatusTime()
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli();
                item.setStatusTime(statusTimeMillis);
            } else {
                item.setStatusTime(0L);
            }

            int pagesCount = (int) pageRepository.countBySite(site);
            int lemmasCount = (int) lemmaRepository.countBySite(site);

            item.setPages(pagesCount);
            item.setLemmas(lemmasCount);

            detailed.add(item);
        }

        StatisticsData data = new StatisticsData();
        data.setTotal(total);
        data.setDetailed(detailed);

        StatisticsResponse response = new StatisticsResponse();
        response.setStatistics(data);
        response.setResult(true);

        return response;
    }
}
