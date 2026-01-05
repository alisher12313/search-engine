package searchengine.controllers;

import org.jsoup.Connection;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import searchengine.dto.statistics.StatisticsResponse;
import searchengine.repository.SiteRepository;
import searchengine.services.IndexingService;
import searchengine.services.SearchService;
import searchengine.services.StatisticsService;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final StatisticsService statisticsService;
    private final IndexingService indexingService;
    private final SearchService searchService;
    private final SiteRepository siteRepository;

    public ApiController(StatisticsService statisticsService, IndexingService indexingService, SearchService searchService, SiteRepository siteRepository) {
        this.statisticsService = statisticsService;
        this.indexingService = indexingService;
        this.searchService = searchService;
        this.siteRepository = siteRepository;
    }

    @GetMapping("/statistics")
    public ResponseEntity<StatisticsResponse> statistics() {
        return ResponseEntity.ok(statisticsService.getStatistics());
    }

    @GetMapping("/startIndexing")
    public ResponseEntity<?> startIndexing(){
        return ResponseEntity.ok().body(indexingService.startIndexing());
    }

    @GetMapping("/stopIndexing")
    public ResponseEntity<?> stopIndexing(){
        return ResponseEntity.ok().body(indexingService.stopIndexing());
    }

    @PostMapping("/indexPage")
    public ResponseEntity<?> indexPage(@RequestParam(name = "url") String url){
        return ResponseEntity.ok(indexingService.indexPage(url));
    }

    @GetMapping("/search")
    public ResponseEntity<?> search(
            @RequestParam String query,
            @RequestParam(required = false) String site,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "20") int limit
    ) {
        Map<String, Object> resp = searchService.search(query, site, offset, limit);

        boolean result = Boolean.TRUE.equals(resp.get("result"));
        if (result) return ResponseEntity.ok(resp);

        String error = (String) resp.get("error");

        if (error != null && error.toLowerCase().contains("пуст")) {
            return ResponseEntity.badRequest().body(resp);
        }
        if (error != null && error.toLowerCase().contains("не проиндексирован")) {
            return ResponseEntity.status(404).body(resp);
        }
        return ResponseEntity.status(500).body(resp);
    }

    @GetMapping("/sites")
    public ResponseEntity<?> sites() {
        return ResponseEntity.ok(
                siteRepository.findAll().stream()
                        .map(s -> Map.of("url", s.getUrl(), "name", s.getName()))
                        .toList()
        );
    }
}
