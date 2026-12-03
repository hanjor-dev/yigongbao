package com.yigongbao.module.order.service;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublicOrderCodeGeneratorTest {
    @Test
    void matchesSqlChecksumVectorsIncludingValuesLargerThanAnInt() {
        assertEquals("JOYE2612M583672", PublicOrderCodeGenerator.format("2612", "583672"));
        assertEquals("JOYE9901" + "ABCDEFGHJKMNPQRSTUVWXYZ".charAt((int)(9901999999L % 23)) + "999999",
                PublicOrderCodeGenerator.format("9901", "999999"));
    }

    @Test
    void monthComesFromFormalIssueTimeAndSuffixUsesDigitsTwoToNine() {
        var generator = new PublicOrderCodeGenerator();
        var issuedAt = LocalDateTime.of(2027, 1, 1, 0, 0);
        String code = generator.generate(issuedAt);
        assertTrue(code.matches("JOYE2701[A-HJKMNP-Z][2-9]{6}"));
        assertEquals(PublicOrderCodeGenerator.format("2701", code.substring(9)), code);
    }
}
