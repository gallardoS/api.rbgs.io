package io.rbgs.api.characters;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import io.rbgs.api.characters.CharacterSearchController.Suggestion;
import static org.junit.jupiter.api.Assertions.*;

class CharacterSearchControllerTests {
    @Test void parsesOnlyRegionalCharacterRowsAndDeduplicates() {
        String html = """
                <a class="Link SortTable-row" href="/forever/eu/armory/character/lz-lz">
                    <div class="Character-name">Lz Lz</div><div class="Character-level"><b>60</b> Priest</div>
                </a>
                """;
        var list = CharacterSearchController.parse(html.replace(">60<", ">59<") + html.replace(">60<", ">61<") + html + html + html.replace("/eu/", "/us/").replace("Lz Lz","Other Name"), "eu");
        assertEquals(List.of(new Suggestion("Lz Lz", "EU", "Priest", 60)), list);
        assertNull(CharacterSearchController.parse("<html>Unavailable</html>", "eu"));
    }

    @Test void keepsSameNameAcrossRegionsAndPrioritizesExactMatches() {
        var eu = new Suggestion("Lz Lz", "EU", "Priest", 60);
        var na = new Suggestion("Lz Lz", "NA", "Druid", 60);
        var other = new Suggestion("Lz Lza", "EU", "Mage", 60);
        assertEquals(List.of(na, eu, other),
                CharacterSearchController.merge("lz lz", List.of(other, eu), List.of(na)).characters());
        assertEquals(List.of("NA"), CharacterSearchController.merge("lz", List.of(eu), null).unavailableRegions());
        assertThrows(ResponseStatusException.class, () -> CharacterSearchController.merge("lz", null, null));
    }

    @Test void capsResultsWithoutCrowdingOutEitherRegion() {
        var eu = IntStream.range(0, 20).mapToObj(i -> new Suggestion("Example " + i, "EU", "Priest", 60)).toList();
        var na = new Suggestion("Example Name", "NA", "Mage", 60);
        var rows = CharacterSearchController.merge("ex", eu, List.of(na)).characters();
        assertEquals(12, rows.size());
        assertEquals(na, rows.get(1));
    }
}
