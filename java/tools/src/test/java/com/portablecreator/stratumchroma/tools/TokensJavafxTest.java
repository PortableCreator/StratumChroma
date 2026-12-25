package com.portablecreator.stratumchroma.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** design/tokens.json edited without ./gradlew :tools:tokens fails the build. */
class TokensJavafxTest {
    @Test
    void committedTokensAreGenerated() throws Exception {
        Path repo = Path.of(System.getProperty("repo"));
        String[] out = TokensJavafx.generate(repo);
        // core.autocrlf may check them out with CRLF; git stores LF
        assertEquals(out[0], Files.readString(repo.resolve(TokensJavafx.CSS)).replace("\r\n", "\n"), "tokens.css: run ./gradlew :tools:tokens");
        assertEquals(out[1], Files.readString(repo.resolve(TokensJavafx.JAVA)).replace("\r\n", "\n"), "Tokens.java: run ./gradlew :tools:tokens");
    }
}
