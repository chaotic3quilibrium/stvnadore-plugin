import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.util.Arrays
import java.util.TreeMap
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.16.0"
    id("org.jetbrains.grammarkit") version "2023.3.0.3"
}

group = "io.github.chaotic3quilibrium"
version = "2.2.0-SNAPSHOT"

repositories {
    mavenLocal() // Prioritize local Maven repository for stvnadore-core SDK
    mavenCentral()
    configurations.all {
        resolutionStrategy {
            cacheChangingModulesFor(0, "seconds")
        }
    }
    intellijPlatform {
        defaultRepositories()
        intellijDependencies()
    }
}

// Custom configuration to resolve the core SDK test fixtures
val stvnFixtures: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

dependencies {
    // 1. Ingest local Maven repository dependencies with sibling classes priority
    val siblingCoreClasses = file("../ij_stvnadore_core/target/classes")
    if (siblingCoreClasses.exists() && siblingCoreClasses.isDirectory) {
        implementation(files(siblingCoreClasses))
    }
    val siblingRepoClientClasses = file("../ij_stvnadore_repository/stvnadore-repository-client/target/classes")
    if (siblingRepoClientClasses.exists() && siblingRepoClientClasses.isDirectory) {
        implementation(files(siblingRepoClientClasses))
    }
    implementation("io.github.chaotic3quilibrium:stvnadore-core:2.2.0-SNAPSHOT")
    implementation("io.github.chaotic3quilibrium:stvnadore-repository-client:2.2.0-SNAPSHOT")
    
    // 2. Local Maven dependency for zip classifier fixtures
    stvnFixtures("io.github.chaotic3quilibrium:stvnadore-core:2.2.0-SNAPSHOT:fixtures@zip")

    // 3. Modern IntelliJ Platform SDK (2025.3) and Testing Frameworks
    intellijPlatform {
        intellijIdea("2025.3")
        bundledPlugin("com.intellij.java")
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.JUnit5)
    }

    implementation("org.jspecify:jspecify:1.0.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:5.10.2")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")
}

// Java & Kotlin Compatibility Options
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// 4. Custom Copy Task Architecture for Classpath-Embedded Fixtures
val extractFixtures by tasks.registering(Sync::class) {
    description = "Extracts test fixtures from the stvnadore-core SDK zip classifier"
    group = "verification"
    dependsOn(stvnFixtures)
    from(stvnFixtures.map { file -> zipTree(file) })
    into(layout.buildDirectory.dir("extracted-fixtures"))
}

// Map the extracted fixtures directly into the test classpath resources
sourceSets {
    main {
        java.srcDirs("src/main/gen")
    }
    test {
        resources {
            srcDir(extractFixtures)
        }
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf(
        "-Xlint:all",
        "-Werror",
        "-Xlint:-missing-explicit-ctor",
        "-Xlint:-requires-automatic",
        "-Xlint:-module",
        "-Xlint:-serial"
    ))
}

intellijPlatform {
    pluginConfiguration {
        id.set("org.stvnadore.plugin")
        name.set("STVN Language Support")
        version.set(project.version.toString())
        description.set("""
            <p>Official IntelliJ Platform language support for <b>Strongly Typed Value Notation (STVN)</b> and Value-Oriented Programming (VOP) schemas and payloads.</p>
            <ul>
              <li><b>Real-Time Schema &amp; Payload Validation:</b> Syntax, type, trait capability, 5-tier metadata facet, <code>:Enum</code> subset, temporal mode, and tagged fenced string validation with 30 configurable inspections and diff-preview quick-fixes.</li>
              <li><b>Rich Hover Cards, Inlay Hints &amp; Navigation:</b> Type lineage and trait tables, multi-radix and UTC timestamp previews, per-hop <code>Ctrl+Click</code> alias and subset navigation, clickable sum-tag inlays, and synchronized fenced string tag refactoring.</li>
              <li><b>Namespace &amp; Package Tooling:</b> Interactive <b>STVN Namespace Dependencies</b> browser (<code>Ctrl+Alt+N</code>) across <code>:defs</code>, <code>:type</code>, and <code>:body</code> scopes, plus the <b>STVN Available Packages</b> locator for <code>:include</code> and <code>:use</code> imports.</li>
              <li><b>Source Formatting &amp; Hermetic Projections:</b> Non-destructive column-aligned formatting (<code>Ctrl+Alt+L</code>), one-click hermetic schema (<code>.stvn_d</code>) and payload (<code>.stvn</code>) extraction, and confirmation-guarded in-place Pretty/Compact IR buffer canonicalization.</li>
              <li><b>Schema Registry Publishing, Diff Resolution, Nominal Epoch Evolution &amp; Remote Browser:</b> Three-tier OS <code>PasswordSafe</code> registry profiles, offline Gate 1/2 pre-flight, Environment-Tiered Pre-Publish Review with Production confirmation gate, side-by-side <code>409</code> Diff Viewer and Local Sandbox draft replacement, undoable Nominal Epoch Evolution, and the interactive <b>Browse Remote Schema Registry...</b> catalog popup.</li>
            </ul>
        """.trimIndent())
        changeNotes.set("""
            <h3>2.1.0 - 2026.12.29</h3>
            <p>Feature release aligning <b>STVN Language Support</b> with <b>STVN 2.1.0</b> (<code>stvnadore-core:2.1.0</code> and <code>stvnadore-repository-client:2.1.0</code>), adding three-tier schema registry configuration, Environment-Tiered Pre-Publish Review, 1-click side-by-side <code>409</code> Diff Viewer and sandbox draft rebinding, undoable Nominal Epoch Evolution, and the interactive Remote Schema Registry Browser.</p>
            <ul>
              <li><b>Three-Tier Schema Registry Profiles &amp; OS PasswordSafe:</b> Configurable IDE-wide, VCS-shareable (<code>.idea/stvnadore-registries.xml</code>), and developer-local workspace registry profiles under <b>Settings | Tools | STVN Schema Registries</b> with <code>PasswordSafe</code> Bearer credential storage and cancellable <code>application/stvn-bin</code> <b>Test Connection</b> health probes.</li>
              <li><b>Bundled <code>:org/stvnadore/repo/v1</code> Control-Plane Schema Support:</b> Read-only synthetic <code>repo_api_v1.stvn_repo.stvn_d</code> navigation, hover documentation, code completion, and zero-warning inspection parity across all 36 control-plane types with strict direct-package <code>:use</code> isolation.</li>
              <li><b>Environment-Tiered Pre-Publish Review &amp; Local Sandbox Fast-Path:</b> Offline Gate 1/2 pre-flight validation, per-file submission locking, background <code>LOCAL_SANDBOX</code> fast-publish, Strategy <code>0x07</code>/<code>0x06</code> wire digest inspection, live asynchronous <code>X-STVN-Dry-Run</code> verdict badge, optional <code>Supersedes CAS Hash</code> lineage selector, and mandatory Production irreversible confirmation gate.</li>
              <li><b>1-Click <code>409</code> Public Diff Viewer, Sandbox Rebind &amp; Nominal Epoch Evolution:</b> Algebraic <code>#Right :SchemaConflictDetail</code> vs. <code>#Left :AliasConflictDetail</code> resolution dialog with public OpenAPI side-by-side STVN diffing, optimistic <code>If-Match-CAS</code> sandbox draft replacement, and undoable <b>Evolve Schema to Next Nominal Epoch...</b> refactoring.</li>
              <li><b>Remote Schema Registry Browser &amp; Escaped CAS Receipt Balloons:</b> Interactive <b>Browse Remote Schema Registry...</b> popup built on <code>ColumnSchemaConfig</code> water-fill column sizing with live 5-column filtering, SHA-256-verified read-only <code>.stvn_d</code> inspection, active-editor diffing (including pretty-projected modular <code>.stvn_di</code> buffers), pure-<code>LF</code> workspace <code>.stvn_d</code> saving, and XML-escaped receipt balloons with 1-click <b>Copy CAS Hash</b>, <b>Copy CAS URI</b>, and <b>Open in Remote Browser</b> actions.</li>
            </ul>
            <h3>2.0.1 - 2026.12.18</h3>
            <p>Patch release aligning <b>STVN Language Support</b> with <b>STVN 2.0.1</b> (<code>stvnadore-core:2.0.1</code>), adding full IDE tooling for the 4-package Two-Tier IEEE-754 &amp; RFC 8259 JSON Standard Library Prelude Bridge and enforcing the Universal Unsigned Zero &amp; Finite Numeric Domain Invariant.</p>
            <ul>
              <li><b>Two-Tier IEEE-754 &amp; RFC 8259 JSON Standard Library Prelude (4 Packages, 55 Symbols):</b>
                <ul>
                  <li>Full <code>:use</code> package completion, multi-segment short-name slicing, direct-package <code>:use</code> membership isolation (preventing child <code>:org/stvnadore/prelude/ieee754/bits</code> symbol leakage into <code>:org/stvnadore/prelude/ieee754</code>), and <code>Alt+Enter</code> <code>:use</code> import quick-fixes across all 4 Standard Library Prelude packages (<code>:org/stvnadore/prelude</code>, <code>:org/stvnadore/prelude/meta</code>, <code>:org/stvnadore/prelude/ieee754</code>, and <code>:org/stvnadore/prelude/ieee754/bits</code> — 47 nominal <code>:Type</code>s and 8 regex <code>#CONST</code>s).</li>
                  <li><code>:Enum</code>-subset- and tuple-element-aware <code>:Union</code> type resolution so untagged bit-exact NaN tuples such as <code>(#QUIET_NAN #POSITIVE 0)</code> on <code>:Ieee754BitExact64</code> and <code>#NEGATIVE_ZERO</code> on RFC 8259 <code>:JsonValue</code> render clickable <code>[#3]</code> / <code>[#4]</code> / <code>[#2]</code> sum-tag trajectories, interior element inlays, in-flight completion, sub-package hover cards, and multi-hop <code>#VARIANT</code> <code>Ctrl+Click</code> navigation (halting safely at <code>#filterExcl</code> boundaries).</li>
                  <li>Synchronized compiler and local inspection validation across packaged and implicit-sum <code>:Enum</code> subsets (<code>E012</code>), redundant union-tag detection (<code>PW006</code> on <code>#3 (#QUIET_NAN #POSITIVE 0)</code>), context-aware payload quick-fixes (<b>Replace with '#NEGATIVE_ZERO'</b> and minimum <code>'1'</code> signaling-NaN payload clamping), and <b>STVN Namespace Dependencies</b> (<code>Ctrl+Alt+N</code>) <code>:body</code> union-branch pruning across the 55-symbol <code>Alt+P</code> Prelude catalog.</li>
                </ul>
              </li>
              <li><b>Universal Unsigned Zero &amp; Finite Numeric Domain Alignment (<code>E009</code>):</b>
                <ul>
                  <li>Real-time <code>E009</code> (<code>ERR_INVALID_NUMERIC_LITERAL</code>) validation rejecting signed negative zero across all integer radices and floating-point modes (<code>-0</code>, <code>-0x0</code>, <code>-0b0</code>, <code>-0o0</code>, <code>-0.0</code>) as well as continuous IEEE-754 subnormal underflow-to-zero literals (<code>&lt;= 2^-150</code> for 32-bit and <code>&lt;= 2^-1075</code> for 64-bit <code>:Float</code>), with accurate astral Unicode UTF-16 highlighting and zero duplicate inspection stacking.</li>
                  <li>Top-priority diff-preview <code>Alt+Enter</code> quick-fixes (<b>Replace negative zero with '0.0'</b> / <b>'0.00'</b>, <b>Replace underflowing literal with '0.0'</b>, and <b>Replace negative zero with '0'</b>) across metadata facets, <code>#CONST</code> definitions, and <code>:body</code> values (including implicit <code>:Option</code>, <code>:Either</code>, and <code>:Union</code> slots), with smart suppression where unsigned zero is invalid (<code>#size</code>, <code>#maxSize</code>, unsigned <code>#maxExcl</code>, and <code>#maxExcl 0.0</code>).</li>
                  <li>Dedicated <code>In Violation</code> <code>E009</code> hover diagnostics across <code>:body</code> values, <code>#CONST</code> declarations, and metadata facets (while preserving <code>Suspended (Degraded Schema)</code> <code>PW006</code> cards), paired with targeted scalar inlay suppression on invalid literals that keeps valid sibling container inlays intact.</li>
                </ul>
              </li>
            </ul>
            <h3>2.0.0 - 2026.12.06</h3>
            <p>Major General Availability release delivering ground-up support for the <b>STVN 2.0.0</b> specification, Value-Oriented Programming (VOP) nominal type discipline, and hermetic schema tooling.</p>
            <ul>
              <li><b>STVN 2.0.0 Language, Module &amp; Type System:</b>
                <ul>
                  <li>Full support for the 6-file STVN 2.0.0 document taxonomy (<code>.stvn</code>, <code>.stvn_i</code>, <code>.stvn_d</code>, <code>.stvn_di</code>, <code>.stvn_b</code>, <code>.stvn_bd</code>), <code>:meta</code> document identity rules, <code>:package</code> namespaces, <code>:include</code> module imports, and <code>:use</code> lexical projections and symbol aliases.</li>
                  <li>Complete coverage of the orthogonal scalar and temporal kernel (<code>:Boolean</code>, arbitrary-width <code>:Int</code>, IEEE-754 and <code>#exact</code> <code>:Float</code>, Unicode scalar <code>:String</code>, <code>:TimeEpoch</code>, and <code>:DateTime</code>), 5-tier metadata facet ordering, <code>:Enum</code> subset chains, and algebraic sum and product types.</li>
                  <li>First-class VOP nominal <code>#CONST</code> enforcement with quick-fixes to reuse or extract nominal types, retype constants safely across modules, or inline constant values.</li>
                </ul>
              </li>
              <li><b>Real-Time Validation, Inspections &amp; Quick-Fixes:</b>
                <ul>
                  <li>30 configurable STVN inspections synchronized with the STVN 2.0.0 compiler for accurate UTF-16 highlighting across Unicode and emoji text, cross-file <code>:include</code> provenance, and per-slot fault isolation.</li>
                  <li>15 context-aware intention actions and diff-preview <code>Alt+Enter</code> quick-fixes for 5-tier metadata facet sorting, interval and capacity clamping, <code>:Float</code> mode configuration, <code>:Enum</code> subset repair, <code>:meta</code> filename synchronization, empty enclosure cleanup, and duplicate <code>:use</code> consolidation.</li>
                  <li>Built-in string escape scrutiny for bidirectional/control code points and shorthand <code>\r</code> escapes (with explicit <code>\u000D</code> quick-fixes).</li>
                </ul>
              </li>
              <li><b>Quick Documentation, Inlay Hints &amp; Navigation:</b>
                <ul>
                  <li>Rich hover cards featuring derived trait tables, 4-radix integer decoding, UTC previews for <code>:TimeEpoch</code> and <code>:DateTime</code>, expanded <code>#CONST</code> sum-spine traces, escape sequence and ZWJ emoji glyph previews, and degraded-schema warnings.</li>
                  <li>Interactive inlay hints with per-hop <code>Ctrl+Click</code> navigation across <code>:use</code> alias chains, multi-hop <code>:Enum</code> subsets, <code>:meta</code> prelude definitions, and clickable <code>[#Some]</code> / <code>[#Right]</code> / <code>[#k]</code> sum-tag inlays.</li>
                  <li>Tagged fenced string (<code>[TAG]</code>) authoring with full-span <code>Shift+F6</code> synchronized tag renaming, 3-way delimiter jumping (<code>Ctrl+[</code> / <code>Ctrl+]</code>, <code>Ctrl+Shift+M</code>, <code>Ctrl+Click</code>), and lossless simple/fenced <code>[RAW]</code> conversions.</li>
                </ul>
              </li>
              <li><b>Namespace Browser, Formatting &amp; Hermetic Projections:</b>
                <ul>
                  <li><b>STVN Namespace Dependencies</b> (<code>Ctrl+Alt+N</code>) dialog with live <code>:defs</code> / <code>:type</code> / <code>:body</code> scope switching, dependency depth metrics, and symbol search, paired with the <b>STVN Available Packages</b> locator popup for unresolved <code>:use</code> imports.</li>
                  <li>Non-destructive <code>Ctrl+Alt+L</code> source formatting with automatic <code>:meta</code> and 5-tier facet sorting, tabular column and trailing <code>//</code> comment alignment, and confirmation-guarded single-line container and map-entry collapse.</li>
                  <li>One-click <b>Extract Hermetic Schema (<code>.stvn_d</code>)</b>, <b>Extract Hermetic Payload (<code>.stvn</code>)</b>, and confirmation-guarded in-place <b>Pretty / Compact IR</b> buffer canonicalization.</li>
                </ul>
              </li>
            </ul>
        """.trimIndent())
        vendor {
            name.set("chaotic3quilibrium")
            email.set("jim.oflaherty.jr@gmail.com")
            url.set("https://github.com/chaotic3quilibrium/stvnadore-plugin")
        }
        ideaVersion {
            sinceBuild.set("253.0")
        }
    }

    publishing {
        token.set(providers.environmentVariable("JETBRAINS_MARKETPLACE_TOKEN"))
    }

    buildSearchableOptions.set(false)
    instrumentCode.set(false)
}

@DisableCachingByDefault(because = "Synchronizes local sibling module classes into prepared IntelliJ sandbox library JARs in place")
abstract class SyncSiblingCoreTask : DefaultTask() {
    @get:Input
    abstract val jarNamePrefix: Property<String>

    @get:Internal
    abstract val siblingClassesDir: DirectoryProperty

    @get:Internal
    abstract val sandboxRootDir: DirectoryProperty

    @get:Input
    abstract val targetPluginsDirName: Property<String>

    init {
        jarNamePrefix.convention("stvnadore-core-")
    }

    @TaskAction
    fun sync() {
        if (!siblingClassesDir.isPresent || !sandboxRootDir.isPresent) {
            return
        }
        val siblingClasses = siblingClassesDir.get().asFile
        if (!siblingClasses.exists() || !siblingClasses.isDirectory) {
            return
        }
        val sandboxRoot = sandboxRootDir.get().asFile
        if (!sandboxRoot.exists() || !sandboxRoot.isDirectory) {
            return
        }

        val siblingFiles = collectSiblingFiles(siblingClasses)
        if (siblingFiles.isEmpty()) {
            return
        }

        val jarPrefix = jarNamePrefix.get()
        val targetDirName = targetPluginsDirName.get()
        val excludedDirNames = setOf(
            "system",
            "system-test",
            "config",
            "config-test",
            "log",
            "log-test",
            if (targetDirName == "plugins") "plugins-test" else "plugins"
        )

        val targetJars = sandboxRoot.walkTopDown()
            .onEnter { dir -> dir == sandboxRoot || dir.name !in excludedDirNames }
            .filter { file ->
                file.isFile &&
                    isTargetBinaryJar(file.name, jarPrefix) &&
                    hasAncestorNamed(file, sandboxRoot, targetDirName)
            }
            .sortedBy { it.absolutePath }
            .toList()

        targetJars.forEach { targetJar ->
            cleanupStaleTempFiles(targetJar.parentFile, jarPrefix)
            val differingCount = countDifferingOrMissingEntries(targetJar, siblingFiles)
            if (differingCount == 0) {
                logger.info("Sibling classes already match sandbox library: ${targetJar.absolutePath}")
            } else {
                logger.lifecycle(
                    "Syncing $differingCount updated sibling file(s) into: ${targetJar.absolutePath}"
                )
                rewriteJarAtomically(targetJar, siblingClasses, siblingFiles, differingCount)
            }
        }
    }

    private fun isTargetBinaryJar(fileName: String, jarPrefix: String): Boolean =
        fileName.startsWith(jarPrefix) &&
            fileName.endsWith(".jar") &&
            !fileName.endsWith("-sources.jar") &&
            !fileName.endsWith("-javadoc.jar") &&
            !fileName.endsWith("-tests.jar") &&
            !fileName.endsWith("-cli.jar")

    private fun hasAncestorNamed(file: File, stopExclusive: File, expectedName: String): Boolean {
        var current: File? = file.parentFile
        while (current != null && current != stopExclusive) {
            if (current.name == expectedName) {
                return true
            }
            current = current.parentFile
        }
        return false
    }

    private fun collectSiblingFiles(siblingClasses: File): Map<String, File> {
        val sorted = TreeMap<String, File>()
        siblingClasses.walkTopDown()
            .filter { it.isFile }
            .forEach { sourceFile ->
                val relPath = sourceFile.relativeTo(siblingClasses).invariantSeparatorsPath.trimStart('/')
                if (relPath.isNotEmpty()) {
                    sorted[relPath] = sourceFile
                }
            }
        return sorted
    }

    private fun cleanupStaleTempFiles(libDir: File?, jarPrefix: String) {
        val candidates = libDir?.listFiles() ?: return
        for (candidate in candidates) {
            if (!candidate.isFile || !candidate.name.endsWith(".tmp")) {
                continue
            }
            if (candidate.name.startsWith("zipfstmp") ||
                (candidate.name.startsWith(jarPrefix) && candidate.name.contains(".sync-"))
            ) {
                deleteQuietly(candidate.toPath())
            }
        }
    }

    private fun countDifferingOrMissingEntries(coreJar: File, siblingFiles: Map<String, File>): Int {
        val jarBuf = ByteArray(8192)
        val fileBuf = ByteArray(8192)
        var differingCount = 0
        try {
            ZipFile(coreJar).use { zipFile ->
                for ((relPath, sourceFile) in siblingFiles) {
                    val entry = zipFile.getEntry(relPath)
                    if (entry == null || entry.isDirectory) {
                        differingCount++
                    } else if (entry.size != -1L && entry.size != sourceFile.length()) {
                        differingCount++
                    } else {
                        val identical = zipFile.getInputStream(entry).use { jarStream ->
                            Files.newInputStream(sourceFile.toPath()).use { fileStream ->
                                streamsMatchByteForByte(jarStream, fileStream, jarBuf, fileBuf)
                            }
                        }
                        if (!identical) {
                            differingCount++
                        }
                    }
                }
            }
        } catch (zipEx: ZipException) {
            throw GradleException(
                "Cannot read corrupted sandbox library '${coreJar.absolutePath}'. " +
                    "Run './gradlew cleanSandbox' and re-run the Gradle task.",
                zipEx
            )
        }
        return differingCount
    }

    private fun streamsMatchByteForByte(
        first: InputStream,
        second: InputStream,
        firstBuf: ByteArray,
        secondBuf: ByteArray
    ): Boolean {
        while (true) {
            val firstRead = first.readNBytes(firstBuf, 0, firstBuf.size)
            val secondRead = second.readNBytes(secondBuf, 0, secondBuf.size)
            if (firstRead != secondRead) {
                return false
            }
            if (firstRead == 0) {
                return true
            }
            if (!Arrays.equals(firstBuf, 0, firstRead, secondBuf, 0, secondRead)) {
                return false
            }
        }
    }

    private fun rewriteJarAtomically(
        coreJar: File,
        siblingClasses: File,
        siblingFiles: Map<String, File>,
        differingCount: Int
    ) {
        val targetPath = coreJar.toPath()
        val tempJar = targetPath.resolveSibling("${coreJar.name}.sync-${UUID.randomUUID()}.tmp")
        val copyBuf = ByteArray(8192)
        try {
            val writtenEntries = HashSet<String>()
            ZipFile(coreJar).use { existingZip ->
                ZipOutputStream(BufferedOutputStream(Files.newOutputStream(tempJar))).use { zos ->
                    val entries = existingZip.entries()
                    while (entries.hasMoreElements()) {
                        val existingEntry = entries.nextElement()
                        val entryName = existingEntry.name
                        if (!writtenEntries.add(entryName)) {
                            continue
                        }
                        val replacementFile = if (!existingEntry.isDirectory) siblingFiles[entryName] else null
                        if (replacementFile != null) {
                            writeFileEntry(zos, entryName, replacementFile, copyBuf)
                        } else {
                            val preservedEntry = ZipEntry(entryName)
                            existingEntry.lastModifiedTime?.let { preservedEntry.lastModifiedTime = it }
                            zos.putNextEntry(preservedEntry)
                            if (!existingEntry.isDirectory) {
                                existingZip.getInputStream(existingEntry).use { input ->
                                    copyStream(input, zos, copyBuf)
                                }
                            }
                            zos.closeEntry()
                        }
                    }

                    for ((relPath, sourceFile) in siblingFiles) {
                        if (relPath !in writtenEntries) {
                            ensureParentDirectories(zos, relPath, writtenEntries)
                            writtenEntries.add(relPath)
                            writeFileEntry(zos, relPath, sourceFile, copyBuf)
                        }
                    }
                }
            }

            try {
                Files.move(
                    tempJar,
                    targetPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempJar,
                    targetPath,
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (lockEx: FileSystemException) {
            deleteQuietly(tempJar)
            throw GradleException(
                "Cannot update locked sandbox library '${targetPath.toAbsolutePath()}': " +
                    "$differingCount class or resource file(s) in '${siblingClasses.absolutePath}' differ from the sandbox JAR, " +
                    "but another process holds a Windows file lock on '${targetPath.fileName}'. " +
                    "Close the running 'runIde' IntelliJ IDEA sandbox instance and re-run the Gradle task.",
                lockEx
            )
        } finally {
            deleteQuietly(tempJar)
        }
    }

    private fun ensureParentDirectories(
        zos: ZipOutputStream,
        relPath: String,
        writtenEntries: MutableSet<String>
    ) {
        var slashIdx = relPath.indexOf('/')
        while (slashIdx > 0) {
            val dirEntryName = relPath.substring(0, slashIdx + 1)
            if (writtenEntries.add(dirEntryName)) {
                zos.putNextEntry(ZipEntry(dirEntryName))
                zos.closeEntry()
            }
            slashIdx = relPath.indexOf('/', slashIdx + 1)
        }
    }

    private fun writeFileEntry(
        zos: ZipOutputStream,
        entryName: String,
        sourceFile: File,
        copyBuf: ByteArray
    ) {
        val entry = ZipEntry(entryName)
        entry.lastModifiedTime = FileTime.fromMillis(sourceFile.lastModified())
        zos.putNextEntry(entry)
        Files.newInputStream(sourceFile.toPath()).use { input ->
            copyStream(input, zos, copyBuf)
        }
        zos.closeEntry()
    }

    private fun copyStream(input: InputStream, output: OutputStream, buffer: ByteArray) {
        while (true) {
            val read = input.read(buffer)
            if (read < 0) {
                break
            }
            output.write(buffer, 0, read)
        }
    }

    private fun deleteQuietly(path: Path) {
        try {
            Files.deleteIfExists(path)
        } catch (_: IOException) {
            // Best-effort cleanup of temporary sibling archive.
        }
    }
}

val syncSiblingRepoClientToSandbox by tasks.registering(SyncSiblingCoreTask::class) {
    description = "Syncs sibling repository-client classes to main IDE sandbox plugin libraries (plugins/)"
    group = "verification"
    jarNamePrefix.set("stvnadore-repository-client-")
    siblingClassesDir.set(layout.projectDirectory.dir("../ij_stvnadore_repository/stvnadore-repository-client/target/classes"))
    sandboxRootDir.set(layout.projectDirectory.dir(".intellijPlatform/sandbox"))
    targetPluginsDirName.set("plugins")
    mustRunAfter(tasks.prepareSandbox)
}

val syncSiblingCoreToSandbox by tasks.registering(SyncSiblingCoreTask::class) {
    description = "Syncs sibling core and repository-client classes to main IDE sandbox plugin libraries (plugins/)"
    group = "verification"
    jarNamePrefix.set("stvnadore-core-")
    siblingClassesDir.set(layout.projectDirectory.dir("../ij_stvnadore_core/target/classes"))
    sandboxRootDir.set(layout.projectDirectory.dir(".intellijPlatform/sandbox"))
    targetPluginsDirName.set("plugins")
    dependsOn(syncSiblingRepoClientToSandbox)
    mustRunAfter(tasks.prepareSandbox)
}

val syncSiblingRepoClientToTestSandbox by tasks.registering(SyncSiblingCoreTask::class) {
    description = "Syncs sibling repository-client classes to test IDE sandbox plugin libraries (plugins-test/)"
    group = "verification"
    jarNamePrefix.set("stvnadore-repository-client-")
    siblingClassesDir.set(layout.projectDirectory.dir("../ij_stvnadore_repository/stvnadore-repository-client/target/classes"))
    sandboxRootDir.set(layout.projectDirectory.dir(".intellijPlatform/sandbox"))
    targetPluginsDirName.set("plugins-test")
    mustRunAfter(tasks.prepareTestSandbox)
}

val syncSiblingCoreToTestSandbox by tasks.registering(SyncSiblingCoreTask::class) {
    description = "Syncs sibling core and repository-client classes to test IDE sandbox plugin libraries (plugins-test/)"
    group = "verification"
    jarNamePrefix.set("stvnadore-core-")
    siblingClassesDir.set(layout.projectDirectory.dir("../ij_stvnadore_core/target/classes"))
    sandboxRootDir.set(layout.projectDirectory.dir(".intellijPlatform/sandbox"))
    targetPluginsDirName.set("plugins-test")
    dependsOn(syncSiblingRepoClientToTestSandbox)
    mustRunAfter(tasks.prepareTestSandbox)
}

tasks.prepareSandbox {
    doLast {
        val noisyBundledPlugins = listOf(
            "com.intellij.kubernetes",
            "com.intellij.docker",
            "com.intellij.microservices.jvm",
            "com.intellij.Clouds.docker.gateway"
        )
        val sandboxDir = (this as Sync).destinationDir
        val disabledFile = sandboxDir.resolve("../config/disabled_plugins.txt").canonicalFile
        disabledFile.parentFile.mkdirs()
        val existing = if (disabledFile.exists()) disabledFile.readLines().map { it.trim() } else emptyList()
        val merged = (existing + noisyBundledPlugins).filter { it.isNotEmpty() }.toSortedSet()
        disabledFile.writeText(merged.joinToString("\n") + "\n")
    }
    finalizedBy(syncSiblingRepoClientToSandbox, syncSiblingCoreToSandbox)
}

tasks.buildPlugin {
    dependsOn(syncSiblingCoreToSandbox)
    exclude("**/zipfstmp*.tmp", "**/*.sync-*.tmp")
}

tasks.runIde {
    dependsOn(syncSiblingCoreToSandbox)
    jvmArgs("-Didea.log.debug.categories=#org.stvnadore")
}

tasks.verifyPluginStructure {
    mustRunAfter(syncSiblingCoreToSandbox)
}

tasks.prepareJarSearchableOptions {
    mustRunAfter(syncSiblingCoreToSandbox)
}

tasks.prepareTestSandbox {
    finalizedBy(syncSiblingRepoClientToTestSandbox, syncSiblingCoreToTestSandbox)
}

tasks.prepareTest {
    dependsOn(syncSiblingCoreToTestSandbox)
}

val mirrorSharedFixtures by tasks.registering {
    description = "Mirrors test fixtures from sibling core repository if present"
    group = "verification"

    val siblingDir = file("../ij_stvnadore_core/shared-fixtures")
    val targetDir = file("src/test/resources/shared-fixtures")

    inputs.dir(siblingDir).optional()
    outputs.dir(targetDir)

    doLast {
        if (siblingDir.exists() && siblingDir.isDirectory) {
            logger.lifecycle("Syncing shared-fixtures from sibling core repository: ${siblingDir.absolutePath}")
            if (targetDir.exists()) {
                targetDir.walkBottomUp().forEach { dst ->
                    if (dst != targetDir) {
                        val rel = dst.relativeTo(targetDir)
                        val src = siblingDir.resolve(rel)
                        if (!src.exists()) {
                            dst.deleteRecursively()
                        }
                    }
                }
            }
            siblingDir.walkTopDown().forEach { src ->
                val rel = src.relativeTo(siblingDir)
                val dst = targetDir.resolve(rel)
                if (src.isDirectory) {
                    dst.mkdirs()
                } else if (!dst.exists() || Files.mismatch(src.toPath(), dst.toPath()) != -1L) {
                    dst.parentFile?.mkdirs()
                    Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        } else {
            logger.warn("WARNING: Sibling core repository fixtures directory not found at: ${siblingDir.absolutePath}. Test execution will proceed with standard classpath assets.")
        }
    }
}

tasks.processTestResources {
    dependsOn(mirrorSharedFixtures)
    val testResourcesDir = destinationDir
    doFirst {
        if (testResourcesDir.exists()) {
            testResourcesDir.deleteRecursively()
        }
    }
}

val unitTest = tasks.register<Test>("unitTest") {
    description = "Runs pure unit tests without the IntelliJ sandbox"
    group = "verification"
    useJUnitPlatform()
    dependsOn(mirrorSharedFixtures)
    
    exclude("**/StvnDiagnosticsTest*.class")
    exclude("**/StvnCommenterTest.class")
    exclude("**/StvnTypeResolverTest.class")
    exclude("**/StvnDegradedSchemaInspectionTest.class")
    exclude("**/StvnInspectionDescriptionsTest.class")
    exclude("**/StvnVariantStyleInspectionTest.class")
    exclude("**/StvnDegenerateCompositeInspectionTest.class")
    exclude("**/StvnDocumentationTest.class")
    exclude("**/StvnDocumentationProviderTest.class")
    exclude("**/StvnCompletionTest.class")
    exclude("**/StvnIncludeCompletionTest.class")
    exclude("**/StvnEnumSubsetCompletionTest.class")
    exclude("**/StvnEnumSubsetQuickFixTest.class")
    exclude("**/StvnWrapSumVariantQuickFixTest.class")
    exclude("**/StvnFencedStringInspectionTest.class")
    exclude("**/StvnTabCharacterInspectionTest.class")
    exclude("**/StvnFencedStringTagRenameHandlerTest.class")
    exclude("**/StvnDefsOverhaulInspectionsTest.class")
    exclude("**/StvnConstantRangeInspectionTest.class")
    exclude("**/StvnStringCapacityInspectionTest.class")
    exclude("**/StvnFloatPrecisionLossInspectionTest.class")
    exclude("**/StvnExcessiveExactFloatPrecisionInspectionTest.class")
    exclude("**/StvnUnadornedNominalCapacityInspectionTest.class")
    exclude("**/StvnMetadataFacetInspectionTest.class")
    exclude("**/StvnStringCardinalityInspectionTest.class")
    exclude("**/StvnDiscreteIntervalInspectionTest.class")
    exclude("**/StvnTemporalModeInspectionTest.class")
    exclude("**/StvnMetadataOrderInspectionTest.class")
    exclude("**/StvnRedundantFacetOverrideInspectionTest.class")
    exclude("**/StvnRedundantFacetAlignmentTest.class")
    exclude("**/StvnSchemaTypeMetadataTest.class")
    exclude("**/StvnSchemaFormatterTest.class")
    exclude("**/StvnStructureViewTest.class")
    exclude("**/StvnBreadcrumbsTest.class")
    exclude("**/StvnFormatterTest.class")
    exclude("**/StvnGoldenFormatterPluginConformanceTest.class")
    exclude("**/StvnCodeStyleSettingsProviderTest.class")
    exclude("**/StvnDualProjectionActionsTest.class")
    exclude("**/StvnActionThreadingTest.class")
    exclude("**/StvnRenameRefactoringTest.class")
    exclude("**/StvnNamespaceBrowserTest*.class")
    exclude("**/StvnNamespaceBrowserUxAndDepthParityTest*.class")
    exclude("**/StvnNamespaceBrowserTypographyFilterFocusAndFacetOrderTest*.class")
    exclude("**/StvnNamespaceBrowserWindowFitPreludeShortcutAndEnumSortPolishTest*.class")
    exclude("**/StvnNamespaceBrowserEllipsisCompactUseDepthAndWaterFillTest*.class")
    exclude("**/StvnNamespaceBrowserBodyPruningTypeModeAndStableOrderTest*.class")
    exclude("**/StvnUseMapAliasInlayUnificationTest*.class")
    exclude("**/StvnTemplateAndSampleConformanceTest*.class")
    exclude("**/StvnDualGrammarDifferentialTest*.class")
    exclude("**/StvnFileTypeTest.class")
    exclude("**/StvnIconsTest.class")
    exclude("**/StvnIconProviderTest.class")
    exclude("**/StvnTypeReferenceTest.class")
    exclude("**/StvnUnresolvedTypeQuickFixTest.class")
    exclude("**/StvnBareTraitCompletionQuickFixTest.class")
    exclude("**/StvnBatchQuickFixTest.class")
    exclude("**/StvnExternalAnnotatorTest.class")
    exclude("**/StvnMissingMetaInspectionTest.class")
    exclude("**/StvnStemMismatchInspectionTest.class")
    exclude("**/StvnPreludeNavigationTest.class")
    exclude("**/StvnAddMetaBlockIntentionTest.class")
    exclude("**/StvnFileEditorListenerTest.class")
    exclude("**/StvnPreludeConstantDocumentationTest.class")
    exclude("**/StvnMetaVisibilityAndWolfTest.class")
    exclude("**/StvnReservedPackageAndDomainPluginTest.class")
    exclude("**/StvnFileIdentityRenameQuickFixTest.class")
    exclude("**/StvnIdentityHardeningTest.class")
    exclude("**/StvnMissingNominalCapacityInspectionTest.class")
    exclude("**/StvnTimeEpochHoverTest.class")
    exclude("**/StvnSuspiciousEpochMagnitudeInspectionTest.class")
    exclude("**/StvnTypeInlayHintsTest.class")
    exclude("**/StvnDuplicateDiagnosticsIntegrationTest*.class")
    exclude("**/StvnSemanticHoverContractTest.class")
    exclude("**/StvnTraitViolationNavigationAndHealingTest.class")
    exclude("**/StvnFacetAllowlistAndCoreDiagnosticParityTest.class")
    exclude("**/StvnTradingWorkflowIntegrationTest.class")
    exclude("**/StvnPayloadValueQuickFixTest.class")
    exclude("**/StvnCtrlClickNavigationTest.class")
    exclude("**/StvnRootSectionCohesionInspectionAndQuickFixTest*.class")
    exclude("**/StvnSimpleStringHighlightingLexerTest*.class")
    exclude("**/StvnTemporalConstantAndLiteralHoverTest*.class")
    exclude("**/StvnPreludeFencedRegexHermeticUseAndHoverParityTest*.class")
    exclude("**/StvnConvertEscapedStringToFencedIntentionTest*.class")
    exclude("**/StvnFlattenActionsTest*.class")
    exclude("**/StvnHermeticIncludeQuickFixParityTest*.class")
    exclude("**/StvnGauntletV8Batch2StringAndEpochDxTest*.class")
    exclude("**/StvnGauntletV8Batch3HoverAndSumTrajectoryTest*.class")
    exclude("**/StvnGauntletV8Batch4CrossFilePsiAndReorderDxTest*.class")
    exclude("**/StvnVopProjectionMenuMatrixTest*.class")
    exclude("**/StvnSumTagRedundancySoundnessTest*.class")
    exclude("**/StvnSimpleStringEscapeHighlightAndHoverParityTest*.class")
    exclude("**/StvnGauntletV9Batch2PluginParityTest*.class")
    exclude("**/StvnGauntletV9Batch3GrammarUseAndHoverParityTest*.class")
    exclude("**/StvnGauntletV9Batch3PluginRemediationTest*.class")
    exclude("**/StvnPluginDiagnosticSuffixTotalityAndConstSpineHoverTest*.class")
    exclude("**/StvnHoverTraitViolationGatingTest*.class")
    exclude("**/StvnPluginPureIncludeAndStage12RemediationTest*.class")
    exclude("**/StvnCompositeConstInlayHintsAndMenuAuditTest*.class")
    exclude("**/StvnUnresolvedUsePackageAndCanonicalizeGuardTest*.class")
    exclude("**/StvnGauntletV10Batch1PluginParityAndDxTest*.class")
    exclude("**/StvnGauntletV10Stage1PluginMetaDisjointParityTest*.class")
    exclude("**/StvnGauntletV10Batch2PluginQuickFixParityTest*.class")
    exclude("**/StvnGauntletV10Batch3TraitQuickFixAndConstInlayParityTest*.class")
    exclude("**/StvnGauntletV10Batch4PluginKeywordOrderAndPoisonedConstDxTest*.class")
    exclude("**/StvnContainerLayoutIntentionsTest*.class")
    exclude("**/StvnUseMapAliasConstantValidationTest*.class")
    exclude("**/StvnStringEscapeScrutinyInspectionTest*.class")
    exclude("**/StvnStringEscapeHoverDocumentationTest*.class")
    exclude("**/StvnStringCharacterHygieneParityTest*.class")
    exclude("**/StvnGauntletV11Batch1PluginRemediationTest*.class")
    exclude("**/StvnGauntletV11Batch2PluginRemediationTest*.class")
    exclude("**/StvnGauntletV11Batch3PackageScopeAndNominalTypeTest*.class")
    exclude("**/StvnGauntletV11PostBatch3PluginSyncAndUnicodeTest*.class")
    exclude("**/StvnFencedStringRoundTripAndIntentionPriorityTest*.class")
    exclude("**/StvnCapacitySplitAndMapEntryIntentionsTest*.class")
    exclude("**/StvnFencedStringRenameAndNavigationTest*.class")
    exclude("**/StvnConsolidateDuplicateUseQuickFixTest*.class")
    exclude("**/StvnGauntletV11Batch4PluginRemediationTest*.class")
    exclude("**/StvnConfirmationGuardedCollapseTest*.class")
    exclude("**/StvnVopNominalConstDisciplinePluginTest*.class")
    exclude("**/StvnGauntletV12ConsolidatedPluginRemediationTest*.class")
    exclude("**/StvnGauntletV13PluginRemediationTest*.class")
    exclude("**/StvnGauntletV14PluginRemediationTest*.class")
    exclude("**/StvnExplicitSumContainerInlayAndLexicalModeTest*.class")
    exclude("**/StvnUniversalUnsignedZeroPluginAlignmentTest*.class")
    exclude("**/StvnIeee754AndJsonPreludePluginAlignmentTest*.class")
    exclude("**/StvnRepoApiPreludeBridgeTest*.class")
    exclude("**/StvnRegistrySettingsPersistenceAndPasswordSafeTest*.class")
    exclude("**/StvnPublishSchemaActionAndPreFlightTest*.class")
    exclude("**/StvnPrePublishReviewAndFastPathTest*.class")
    exclude("**/StvnConflictDiffAndSandboxRebindTest*.class")
    exclude("**/StvnNominalEpochEvolutionTest*.class")
    exclude("**/StvnRemoteRegistryBrowserPopupTest*.class")
    
    classpath = sourceSets.test.get().runtimeClasspath.filter { file ->
        val path = file.absolutePath.replace('\\', '/').lowercase()
        !path.contains("jetbrains") &&
        !path.contains("intellij") &&
        !path.contains("idea") &&
        !path.contains("plugins")
    }
    testClassesDirs = sourceSets.test.get().output.classesDirs
    
    jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    maxHeapSize = "2g"
}


tasks.test {
    dependsOn(unitTest)
    dependsOn(syncSiblingCoreToTestSandbox)
    enabled = true
    jvmArgs("-Xss16m")
    maxHeapSize = "4g"
}

tasks.generateLexer {
    sourceFile.set(file("src/main/grammar/stvn.flex"))
    targetOutputDir.set(layout.projectDirectory.dir("src/main/gen/org/stvnadore/parser"))
    purgeOldFiles.set(false)
}

tasks.generateParser {
    sourceFile.set(file("src/main/grammar/stvn.bnf"))
    targetRootOutputDir.set(layout.projectDirectory.dir("src/main/gen"))
    pathToParser.set("org/stvnadore/parser/StvnParser.java")
    pathToPsiRoot.set("org/stvnadore/psi")
    val psiOutputDir = layout.projectDirectory.dir("src/main/gen/org/stvnadore/psi").asFile
    doFirst {
        if (psiOutputDir.exists()) {
            psiOutputDir.deleteRecursively()
        }
    }
    purgeOldFiles.set(false)
}

tasks.compileJava {
    dependsOn(tasks.generateLexer, tasks.generateParser)
}

tasks.javadoc {
    exclude("org/stvnadore/psi/**")
    exclude("org/stvnadore/parser/**")
    exclude("org/stvnadore/plugin/psi/**")
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        charSet = "UTF-8"
        addStringOption("Xdoclint:all,-missing", "-quiet")
        addBooleanOption("Werror", true)
    }
}
