package net.tfminecraft.tfmccore.guide;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WikiWordsTest {

    @Test
    void wordsLoseAccentsCaseAndPunctuation() {
        assertEquals(List.of("whats", "a", "cafe", "3d"), WikiWords.split("What's a CAFÉ, 3D?!"));
        assertEquals(List.of(), WikiWords.split(" ?! "));
    }

    @ParameterizedTest
    @CsvSource({"injuries,injury", "boxes,box", "dresses,dress", "horses,horse", "glass,glass", "breeding,breed", "sitting,sit",
            "forging,forge", "ringing,ring", "rolled,roll", "need,need", "armour,armor", "crafted,craft", "ring,ring", "iris,iris"})
    void pluralsAndVerbEndingsMeetTheirPlainWord(String word, String stem) {
        assertEquals(stem, WikiWords.stem(word));
    }

    @ParameterizedTest
    @CsvSource({"blink,blind,false", "hores,horse,true", "horse,horse,false", "hors,horse,true", "injurey,injury,true",
            "windridre,windrider,true", "windirder,windrider,true", "windmill,windrider,false", "a,windrider,false", "ingotss,ingots,true"})
    void aSmallTypoIsTheSameWord(String typed, String word, boolean same) {
        assertEquals(same, WikiWords.similar(typed, word));
    }
}
