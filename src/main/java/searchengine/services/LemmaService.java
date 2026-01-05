package searchengine.services;

import lombok.RequiredArgsConstructor;
import org.apache.lucene.morphology.russian.RussianLuceneMorphology;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
@Service
@RequiredArgsConstructor
public class LemmaService {

    private final RussianLuceneMorphology russianMorphology;

    public Map<String, Integer> getLemma(String sentence){
        Map<String, Integer> counts = new HashMap<>();

        if (sentence == null || sentence.isBlank()) {
            return counts;
        }

        sentence = sentence.toLowerCase()
                .replaceAll("[^а-яёa-z0-9\\s-]", " ")
                .trim();

        if (sentence.isEmpty()) {
            return counts;
        }

        String[] words = sentence.split("\\s+");

        for (String word : words) {
            if (word.isBlank()) {
                continue;
            }

            if (word.length() < 2) {
                continue;
            }

            List<String> morphInfo;
            try {
                morphInfo = russianMorphology.getMorphInfo(word);
            } catch (Exception e) {
                continue;
            }

            if (isPartOfSpeech(morphInfo)) {
                continue;
            }

            List<String> normalForms = russianMorphology.getNormalForms(word);
            if (normalForms.isEmpty()) {
                continue;
            }

            String lemma = normalForms.get(0);
            int count = counts.getOrDefault(lemma, 0);
            counts.put(lemma, count + 1);
        }

        return counts;
    }

    private boolean isPartOfSpeech(List<String> list){
        for (String info : list) {
            if (info.contains("МЕЖД") ||
                    info.contains("СОЮЗ") ||
                    info.contains("ПРЕДЛ") ||
                    info.contains("ЧАСТ")) {
                return true;
            }
        }
        return false;
    }

    public String clearHtml(String html){
        if (html == null || html.isBlank()) {
            return "";
        }
        return Jsoup.parse(html).text();
    }
}
