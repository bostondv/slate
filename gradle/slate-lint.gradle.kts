import org.gradle.api.GradleException

/**
 * SLATE Architecture & Factory/Saville Design System Lint Task (BOZ-20).
 *
 * Enforces:
 * 1. No raw Modifier.shadow( / .shadow( in ui/components/ (GPU jank ban on 10-foot TV cards).
 * 2. No GlobalScope anywhere in app/src/main/java/ or slate-core/src/.
 * 3. No conditional .padding( directly inside isFocused branches in SlateFocusable.kt (layout shift ban).
 * 4. No raw Color(0xFF... literals in ui/screens/ or ui/components/ outside the explicit allowlist.
 */
tasks.register("slateLint") {
    group = "verification"
    description = "Enforces SLATE architecture and Factory/Saville design system rules."

    // Captured here: the configuration cache cannot keep a reference to this script
    val root = layout.projectDirectory.asFile

    doLast {
        val srcRoot = root.resolve("app/src/main/java")
        val coreSrcRoot = root.resolve("slate-core/src")
        val uiComponentsDir = root.resolve("app/src/main/java/com/slate/tv/ui/components")
        val uiScreensDir = root.resolve("app/src/main/java/com/slate/tv/ui/screens")
        val slateFocusableFile = root.resolve("app/src/main/java/com/slate/tv/ui/components/SlateFocusable.kt")

        val rawColorAllowlist = setOf(
            "SlateTheme.kt",
            "SlateBrandMark.kt",
            "ProfilesScreen.kt",
            "LiveTvScreen.kt",
            "ProvidersScreen.kt",
        )

        val violations = mutableListOf<String>()

        fun stripLineComment(line: String): String {
            val idx = line.indexOf("//")
            return if (idx >= 0) line.substring(0, idx) else line
        }

        fun relPath(f: File): String = f.relativeTo(root).path

        // Rule 1: Ban Modifier.shadow( / .shadow( in ui/components/
        val shadowRegex = Regex("""(?:Modifier\s*\.)?shadow\s*\(""")
        if (uiComponentsDir.exists()) {
            uiComponentsDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, rawLine ->
                        val code = stripLineComment(rawLine)
                        if (shadowRegex.containsMatchIn(code)) {
                            violations += "${relPath(file)}:${idx + 1}: [NO_CARD_SHADOW] Raw Modifier.shadow() is banned in ui/components/ (causes GPU jank on TV cards)."
                        }
                    }
                }
        }

        // Rule 2: Ban GlobalScope anywhere in app/src/main/java/
        val globalScopeRegex = Regex("""\bGlobalScope\b""")
        listOf(srcRoot, coreSrcRoot).filter { it.exists() }.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, rawLine ->
                        val code = stripLineComment(rawLine)
                        if (globalScopeRegex.containsMatchIn(code)) {
                            violations += "${relPath(file)}:${idx + 1}: [NO_GLOBAL_SCOPE] GlobalScope is banned; use viewModelScope, lifecycleScope, or an injected CoroutineScope."
                        }
                    }
                }
        }

        // Rule 3: Ban conditional .padding( directly inside isFocused branches in SlateFocusable.kt
        val ifFocusedRegex = Regex("""\bif\s*\([^)]*\bisFocused\b[^)]*\)""")
        val paddingCallRegex = Regex("""\.padding\s*\(""")
        if (slateFocusableFile.exists()) {
            val lines = slateFocusableFile.readLines()
            var inFocusedBranch = false
            var braceDepth = 0

            lines.forEachIndexed { idx, rawLine ->
                val code = stripLineComment(rawLine)

                if (!inFocusedBranch && ifFocusedRegex.containsMatchIn(code)) {
                    // Single-line conditional padding: e.g., if (isFocused) Modifier.padding(...)
                    if (paddingCallRegex.containsMatchIn(code)) {
                        violations += "${relPath(slateFocusableFile)}:${idx + 1}: [NO_FOCUS_LAYOUT_SHIFT] Conditional .padding() inside an isFocused branch causes layout shift on D-pad focus."
                    }
                    val opens = code.count { it == '{' }
                    val closes = code.count { it == '}' }
                    if (opens > closes) {
                        inFocusedBranch = true
                        braceDepth = opens - closes
                    }
                } else if (inFocusedBranch) {
                    if (paddingCallRegex.containsMatchIn(code)) {
                        violations += "${relPath(slateFocusableFile)}:${idx + 1}: [NO_FOCUS_LAYOUT_SHIFT] Conditional .padding() inside an isFocused branch causes layout shift on D-pad focus."
                    }
                    braceDepth += code.count { it == '{' } - code.count { it == '}' }
                    if (braceDepth <= 0) {
                        inFocusedBranch = false
                        braceDepth = 0
                    }
                }
            }
        }

        // Rule 4: Ban raw Color(0xFF... in ui/screens/ and ui/components/ outside allowlist
        val rawColorRegex = Regex("""\bColor\s*\(\s*0x[Ff]{2}""")
        listOf(uiScreensDir, uiComponentsDir)
            .filter { it.exists() }
            .forEach { dir ->
                dir.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" && it.name !in rawColorAllowlist }
                    .forEach { file ->
                        file.readLines().forEachIndexed { idx, rawLine ->
                            val code = stripLineComment(rawLine)
                            if (rawColorRegex.containsMatchIn(code)) {
                                violations += "${relPath(file)}:${idx + 1}: [NO_RAW_COLOR] Hardcoded Color(0xFF...) is banned outside allowlist; use SlateTheme.colors tokens."
                            }
                        }
                    }
            }

        if (violations.isNotEmpty()) {
            logger.error("SLATE Lint found ${violations.size} violation(s):")
            violations.forEach { logger.error("  $it") }
            throw GradleException("slateLint failed with ${violations.size} violation(s).")
        } else {
            logger.lifecycle("slateLint PASSED (0 violations).")
        }
    }
}
