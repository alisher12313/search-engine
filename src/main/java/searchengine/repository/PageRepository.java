package searchengine.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import searchengine.model.Page;
import searchengine.model.Site;

import java.util.List;
import java.util.Optional;

@Repository
public interface PageRepository extends JpaRepository<Page, Integer> {
    boolean existsByPathAndSite(String url, Site site);

    long countBySite(Site site);

    Optional<Page> findByPathAndSite(String path, Site site);
}
