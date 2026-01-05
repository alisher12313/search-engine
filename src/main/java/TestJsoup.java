import org.apache.lucene.morphology.LuceneMorphology;
import org.apache.lucene.morphology.russian.RussianLuceneMorphology;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;


import java.awt.datatransfer.StringSelection;
import java.util.List;

public class TestJsoup {
    public static void main(String[] args) throws Exception {

//        Document doc = Jsoup.connect("https://www.playback.ru").get();
//
//        String html = doc.html();
//
//        StringSelection selection = new StringSelection(html);
//        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
//
//        System.out.println("HTML copied to clipboard!");
        LuceneMorphology luceneMorph =
                new RussianLuceneMorphology();
        List<String> wordBaseForms = luceneMorph.getNormalForms("леса");
        wordBaseForms.forEach(System.out::println);
    }
}

