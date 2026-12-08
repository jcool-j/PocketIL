package javax.lang.model;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Minimal stub of the JDK compiler API that the Android runtime (ART) lacks.
 *
 * GraphHopper 9.x calls {@code SourceVersion.isKeyword()} when validating
 * encoded-value names. On the desktop JDK this class comes from the platform;
 * on Android the whole javax.lang.model package is missing, which crashes the
 * unpatched graphhopper-core jar at class-load time. Shipping this stub in the
 * app lets the stock Maven artifact run on ART with no GraphHopper fork.
 *
 * Only the two lookup methods GraphHopper uses are implemented.
 */
public final class SourceVersion {

    private SourceVersion() {}

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "abstract", "continue", "for", "new", "switch", "assert", "default",
            "goto", "package", "synchronized", "boolean", "do", "if", "private",
            "this", "break", "double", "implements", "protected", "throw",
            "byte", "else", "import", "public", "throws", "case", "enum",
            "instanceof", "return", "transient", "catch", "extends", "int",
            "short", "try", "char", "final", "interface", "static", "void",
            "class", "finally", "long", "strictfp", "volatile", "const",
            "float", "native", "super", "while", "_",
            // restricted identifiers / newer keywords
            "var", "yield", "record", "sealed", "permits"));

    /** Returns true if the string is a Java keyword or literal name. */
    public static boolean isKeyword(CharSequence s) {
        return KEYWORDS.contains(s.toString());
    }

    /** Returns true if the string is a syntactically valid Java identifier. */
    public static boolean isName(CharSequence name) {
        String id = name.toString();
        if (id.isEmpty() || isKeyword(id)) {
            return false;
        }
        if (!Character.isJavaIdentifierStart(id.charAt(0))) {
            return false;
        }
        for (int i = 1; i < id.length(); i++) {
            if (!Character.isJavaIdentifierPart(id.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
