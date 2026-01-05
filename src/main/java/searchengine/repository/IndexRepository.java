package searchengine.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import searchengine.model.Lemma;
import searchengine.model.SearchIndex;
import searchengine.model.Page;
import searchengine.model.Site;

import java.util.List;
import java.util.Optional;

@Repository
public interface IndexRepository extends JpaRepository<SearchIndex, Integer> {
    List<SearchIndex> findAllByPage(Page page);

    @Query("""
   select si from SearchIndex si
   where si.lemma = :lemma and si.page.site = :site
   """)
    List<SearchIndex> findAllByLemmaAndSite(@Param("lemma") Lemma lemma, @Param("site") Site site);

    Optional<SearchIndex> findByPageAndLemma(Page page, Lemma lemma);
}
