package com.codingc.client;

import com.codingc.compiler.C11CompilerService;
import com.codingc.compiler.ExecutionResult;
import com.codingc.compiler.ProgramStorage;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Modern Vector-UI ISO C11 IDE for Coding C (Minecraft 26.3 Fabric).
 * Features custom vector controls, full multi-line selection, undo/redo,
 * clipboard (Ctrl+C/X/V), Ctrl+A, Ctrl+D, Ctrl+/, Ctrl+Z/Y, Alt+Up/Down,
 * word navigation, drag/double-click selection, and zero focus-stealing bugs.
 */
public final class CodingCIdeScreen extends Screen {
    private static final int LINE_HEIGHT = 11;
    private static final int GUTTER_WIDTH = 36;
    private static final int MAX_UNDO = 120;

    // Modern dark vector palette
    private static final int BG_BACKDROP = 0xE80D1017;
    private static final int BG_SURFACE = 0xFF151922;
    private static final int BG_EDITOR = 0xFF11141C;
    private static final int BG_GUTTER = 0xFF161A24;
    private static final int BG_CONSOLE = 0xFF0E1118;
    private static final int BORDER_SUBTLE = 0xFF262D3D;
    private static final int BORDER_ACTIVE = 0xFF3B82F6;
    private static final int ACCENT_BLUE = 0xFF3B82F6;
    private static final int ACCENT_GREEN = 0xFF22C55E;
    private static final int ACCENT_RED = 0xFFEF4444;
    private static final int ACCENT_AMBER = 0xFFF59E0B;
    private static final int SELECTION_BG = 0x992563EB;

    private final C11CompilerService compiler;
    private final ProgramStorage storage;
    private String compilerName;
    private final List<String> files = new ArrayList<>();
    private final List<String> codeLines = new ArrayList<>();
    private final List<ConsoleLine> consoleLines = new ArrayList<>();
    private final Set<Integer> errorLines = new HashSet<>();

    private final Deque<EditorSnapshot> undoStack = new ArrayDeque<>();
    private final Deque<EditorSnapshot> redoStack = new ArrayDeque<>();

    private String currentFileName;
    private int cursorLine = 0;
    private int cursorCol = 0;
    private int selAnchorLine = 0;
    private int selAnchorCol = 0;
    private boolean draggingSelection = false;

    private int editorScrollLine = 0;
    private int consoleScrollLine = 0;
    private int fileScroll = 0;
    private boolean editorFocused = true;
    private boolean running = false;
    private String statusText = "Ready • ISO C11";
    private int statusColor = 0xFF4ADE80;

    private EditBox fileNameBox;
    private EditBox stdinBox;
    private final EditorInputTarget editorInputTarget = new EditorInputTarget();

    private final List<VectorButton> toolbarButtons = new ArrayList<>();

    // Layout rects
    private int topBarH = 32;
    private int statusBarH = 18;
    private int sidebarX, sidebarY, sidebarW, sidebarH;
    private int editorX, editorY, editorW, editorH;
    private int consoleX, consoleY, consoleW, consoleH;

    private record ConsoleLine(String text, int color) {
    }

    private record EditorSnapshot(List<String> lines, int cursorLine, int cursorCol, int anchorLine, int anchorCol) {
    }

    private enum ButtonIcon {
        PLAY, CHECK, SAVE, PLUS, TRASH, CLOSE
    }

    private record VectorButton(
            int x, int y, int w, int h,
            String label,
            ButtonIcon icon,
            int bgColor,
            int hoverColor,
            int borderColor,
            int textColor,
            Runnable action
    ) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    public CodingCIdeScreen(C11CompilerService compiler, ProgramStorage storage) {
        super(Component.translatable("screen.coding_c.ide.title"));
        this.compiler = compiler;
        this.storage = storage;
        this.compilerName = compiler.getCompilerDescription();
        refreshFiles();
        if (!files.isEmpty()) {
            this.currentFileName = files.getFirst();
            try {
                setCode(storage.readFile(this.currentFileName), false);
            } catch (IOException e) {
                setCode("", false);
            }
        } else {
            this.currentFileName = "main.c";
            setCode("", false);
        }
        consoleLines.add(new ConsoleLine("Coding C IDE ready — F5: Run • F6: Check • Ctrl+S: Save • Ctrl+A/C/X/V • Ctrl+Z/Y • Ctrl+D • Ctrl+/", 0xFF93C5FD));
    }

    private void refreshFiles() {
        this.files.clear();
        this.files.addAll(storage.listFiles());
        this.fileScroll = Math.max(0, Math.min(fileScroll, Math.max(0, files.size() - 1)));
    }

    private void loadFile(String fileName) {
        try {
            String normalized = storage.normalizeName(fileName);
            String content = storage.readFile(normalized);
            this.currentFileName = normalized;
            if (this.fileNameBox != null) {
                this.fileNameBox.setValue(normalized);
            }
            setCode(content, false);
            this.errorLines.clear();
            this.statusText = "Loaded " + normalized;
            this.statusColor = 0xFF93C5FD;
        } catch (Exception e) {
            this.statusText = "Error: " + e.getMessage();
            this.statusColor = 0xFFF87171;
        }
        focusEditor();
    }

    private void handleCompileResult(ExecutionResult result) {
        this.running = false;
        this.compilerName = result.compilerUsed();
        this.errorLines.clear();
        for (ExecutionResult.CompileDiagnostic d : result.diagnostics()) {
            if (d.severity() == ExecutionResult.CompileDiagnostic.Severity.ERROR) {
                this.errorLines.add(d.line());
            }
        }
        this.consoleLines.clear();

        if (!result.compiled()) {
            this.statusText = "Compile Failed (" + result.compileTimeMs() + " ms)";
            this.statusColor = 0xFFF87171;
            addConsoleBlock("Compilation failed (" + result.compileTimeMs() + " ms):", 0xFFF87171);
            if (!result.compilerOutput().isBlank()) {
                addConsoleBlock(result.compilerOutput(), 0xFFFCA5A5);
            } else if (!result.errorMessage().isBlank()) {
                addConsoleBlock(result.errorMessage(), 0xFFFCA5A5);
            }
        } else if (!result.executed() && !result.timedOut()) {
            this.statusText = "Syntax OK (" + result.compileTimeMs() + " ms)";
            this.statusColor = 0xFF4ADE80;
            addConsoleBlock("ISO C11 syntax check passed (" + result.compileTimeMs() + " ms).", 0xFF4ADE80);
            if (!result.compilerOutput().isBlank()) {
                addConsoleBlock(result.compilerOutput(), 0xFFFDE047);
            }
        } else {
            if (result.timedOut()) {
                this.statusText = "Timed Out (" + result.runTimeMs() + " ms)";
                this.statusColor = 0xFFF87171;
                addConsoleBlock(result.errorMessage(), 0xFFF87171);
            } else {
                this.statusText = String.format("Exit %d • compile %dms • run %dms",
                        result.exitCode(), result.compileTimeMs(), result.runTimeMs());
                this.statusColor = result.exitCode() == 0 ? 0xFF4ADE80 : 0xFFFDE047;
                addConsoleBlock("Program finished with exit code " + result.exitCode()
                        + " (compile " + result.compileTimeMs() + " ms, run " + result.runTimeMs() + " ms)", this.statusColor);
            }
            if (!result.compilerOutput().isBlank()) {
                addConsoleBlock("[Compiler Warnings]\n" + result.compilerOutput(), 0xFFFDE047);
            }
            if (!result.stdout().isEmpty()) {
                addConsoleBlock(result.stdout(), 0xFFF1F5F9);
            }
            if (!result.stderr().isEmpty()) {
                addConsoleBlock("[stderr]\n" + result.stderr(), 0xFFF87171);
            }
        }

        int visible = Math.max(1, (consoleH - 24) / LINE_HEIGHT);
        this.consoleScrollLine = Math.max(0, consoleLines.size() - visible);
    }

    private void addConsoleBlock(String text, int color) {
        if (text == null || text.isEmpty()) return;
        for (String line : text.split("\\r?\\n", -1)) {
            consoleLines.add(new ConsoleLine(line, color));
        }
    }

    private void setCode(String code, boolean recordUndo) {
        if (recordUndo) {
            pushUndo();
        } else {
            undoStack.clear();
            redoStack.clear();
        }
        codeLines.clear();
        if (code == null || code.isEmpty()) {
            codeLines.add("");
        } else {
            String[] split = code.split("\\r?\\n", -1);
            for (String s : split) {
                codeLines.add(s);
            }
        }
        cursorLine = 0;
        cursorCol = 0;
        clearSelection();
        editorScrollLine = 0;
    }

    private String getCode() {
        return String.join("\n", codeLines);
    }

    private void focusEditor() {
        editorFocused = true;
        if (fileNameBox != null) fileNameBox.setFocused(false);
        if (stdinBox != null) stdinBox.setFocused(false);
        setFocused(editorInputTarget);
        Minecraft.getInstance().onTextInputFocusChange(editorInputTarget, true);
    }

    @Override
    public boolean isInputCaptured() {
        return editorFocused || super.isInputCaptured();
    }

    @Override
    public void removed() {
        Minecraft.getInstance().onTextInputFocusChange(editorInputTarget, false);
        super.removed();
    }

    private final class EditorInputTarget implements GuiEventListener, NarratableEntry {
        @Override
        public void setFocused(boolean focused) {
            editorFocused = focused;
            Minecraft.getInstance().onTextInputFocusChange(this, focused);
        }

        @Override
        public boolean isFocused() {
            return editorFocused;
        }

        @Override
        public boolean capturesInput() {
            return editorFocused;
        }

        @Override
        public ScreenRectangle getRectangle() {
            return new ScreenRectangle(editorX, editorY, Math.max(1, editorW), Math.max(1, editorH));
        }

        @Override
        public NarrationPriority narrationPriority() {
            return editorFocused ? NarrationPriority.FOCUSED : NarrationPriority.NONE;
        }

        @Override
        public void updateNarration(NarrationElementOutput output) {
        }
    }

    private void createNewFile() {
        String candidate = nextNewFileName();
        currentFileName = candidate;
        if (fileNameBox != null) {
            fileNameBox.setValue(candidate);
        }
        setCode("", false);
        errorLines.clear();
        cursorLine = 0;
        cursorCol = 0;
        clearSelection();
        statusText = "New file: " + candidate;
        statusColor = 0xFF93C5FD;
        focusEditor();
    }

    private String nextNewFileName() {
        for (int i = 1; i < 999; i++) {
            String name = "prog" + i + ".c";
            if (!files.contains(name) && !name.equals(currentFileName)) {
                return name;
            }
        }
        return "main.c";
    }

    @Override
    protected void init() {
        toolbarButtons.clear();

        int margin = 8;
        int bottomAreaH = Math.max(92, (this.height - topBarH - statusBarH) / 3 - 6);

        sidebarX = margin;
        sidebarY = topBarH + 6;
        sidebarW = Math.min(132, Math.max(96, this.width / 5));
        sidebarH = this.height - sidebarY - statusBarH - 6;

        editorX = sidebarX + sidebarW + 6;
        editorY = sidebarY;
        editorW = this.width - editorX - margin;
        editorH = this.height - editorY - bottomAreaH - statusBarH - 12;

        consoleX = editorX;
        consoleY = editorY + editorH + 6;
        consoleW = editorW;
        consoleH = bottomAreaH;

        int btnY = 6;
        int btnH = 20;
        int x = margin;

        // Compact filename EditBox on top-left
        int fileBoxW = Math.min(118, Math.max(84, sidebarW));
        fileNameBox = new EditBox(this.font, x, btnY, fileBoxW, btnH, Component.literal("File"));
        fileNameBox.setMaxLength(52);
        fileNameBox.setValue(currentFileName);
        fileNameBox.setResponder(v -> currentFileName = v);
        addRenderableWidget(fileNameBox);
        x += fileBoxW + 8;

        // Vector toolbar buttons (never steal keyboard focus from the code editor!)
        toolbarButtons.add(new VectorButton(
                x, btnY, 64, btnH, "Run", ButtonIcon.PLAY,
                0xFF15803D, 0xFF16A34A, 0xFF22C55E, 0xFFFFFFFF,
                () -> {
                    triggerCompile(false);
                    focusEditor();
                }
        ));
        x += 68;

        toolbarButtons.add(new VectorButton(
                x, btnY, 54, btnH, "Check", ButtonIcon.CHECK,
                0xFF1E293B, 0xFF334155, 0xFF475569, 0xFFE2E8F0,
                () -> {
                    triggerCompile(true);
                    focusEditor();
                }
        ));
        x += 58;

        toolbarButtons.add(new VectorButton(
                x, btnY, 50, btnH, "Save", ButtonIcon.SAVE,
                0xFF1D4ED8, 0xFF2563EB, 0xFF3B82F6, 0xFFFFFFFF,
                () -> {
                    triggerSave();
                    focusEditor();
                }
        ));
        x += 54;

        toolbarButtons.add(new VectorButton(
                x, btnY, 48, btnH, "New", ButtonIcon.PLUS,
                0xFF1E293B, 0xFF334155, 0xFF475569, 0xFFE2E8F0,
                this::createNewFile
        ));
        x += 52;

        toolbarButtons.add(new VectorButton(
                x, btnY, 44, btnH, "Del", ButtonIcon.TRASH,
                0xFF3B1920, 0xFF5B1F2A, 0xFF991B1B, 0xFFFCA5A5,
                () -> {
                    if (currentFileName != null && !currentFileName.isBlank()) {
                        try {
                            storage.deleteFile(currentFileName);
                            refreshFiles();
                            statusText = "Deleted " + currentFileName;
                            statusColor = 0xFFFDE047;
                        } catch (Exception e) {
                            statusText = "Error: " + e.getMessage();
                            statusColor = 0xFFF87171;
                        }
                    }
                    focusEditor();
                }
        ));

        toolbarButtons.add(new VectorButton(
                this.width - margin - 22, btnY, 22, btnH, "", ButtonIcon.CLOSE,
                0xFF1E293B, 0xFF7F1D1D, 0xFF334155, 0xFFE2E8F0,
                this::onClose
        ));

        // Register editor text-input target so Minecraft 26.3 enables OS text input (charTyped)
        addWidget(editorInputTarget);

        // Stdin EditBox inside console header
        stdinBox = new EditBox(this.font, consoleX + 44, consoleY + 3, Math.max(80, consoleW - 50), 15, Component.literal("stdin"));
        stdinBox.setMaxLength(1024);
        stdinBox.setHint(Component.literal("stdin input for scanf/fgets..."));
        addRenderableWidget(stdinBox);

        focusEditor();
        refreshFiles();
    }

    private void triggerSave() {
        String name = (fileNameBox != null && !fileNameBox.getValue().isBlank())
                ? fileNameBox.getValue().trim()
                : currentFileName;
        if (name == null || name.isBlank()) name = "main.c";
        if (!name.endsWith(".c")) name += ".c";
        try {
            String saved = storage.saveFile(name, getCode());
            currentFileName = saved;
            if (fileNameBox != null) fileNameBox.setValue(saved);
            refreshFiles();
            statusText = "Saved " + saved;
            statusColor = 0xFF4ADE80;
        } catch (Exception e) {
            statusText = "Save error: " + e.getMessage();
            statusColor = 0xFFF87171;
        }
    }

    private void triggerCompile(boolean compileOnly) {
        if (running) return;
        running = true;
        statusText = compileOnly ? "Checking ISO C11..." : "Compiling & Running ISO C11...";
        statusColor = 0xFFFDE047;
        String code = getCode();
        String stdin = stdinBox != null ? stdinBox.getValue() : "";
        Minecraft client = this.minecraft;
        Map<String, String> env = ClientActionExecutor.buildEnvironment(client);

        CompletableFuture.supplyAsync(() -> compiler.compileAndRun(code, stdin, env, compileOnly, false))
                .thenAccept(result -> client.execute(() -> {
                    if (result.compiled() && !compileOnly) {
                        ClientActionExecutor.executeActions(client, compiler.getConfig(), result.mcActions());
                    }
                    handleCompileResult(result);
                }));
    }

    // ==================== RENDERING (VECTOR UI) ====================

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // 1. Backdrop
        g.fill(0, 0, this.width, this.height, BG_BACKDROP);

        // 2. Top Vector Toolbar
        g.fill(0, 0, this.width, topBarH, BG_SURFACE);
        g.fill(0, topBarH - 1, this.width, topBarH, BORDER_SUBTLE);

        // Draw custom vector toolbar buttons
        for (VectorButton btn : toolbarButtons) {
            boolean hovered = btn.contains(mouseX, mouseY);
            VectorUi.fillCard(g, btn.x, btn.y, btn.w, btn.h, 4,
                    hovered ? btn.hoverColor : btn.bgColor,
                    hovered ? ACCENT_BLUE : btn.borderColor);

            int iconW = btn.icon != null ? 10 : 0;
            int labelW = btn.label.isEmpty() ? 0 : this.font.width(btn.label);
            int totalW = iconW + labelW;
            int startX = btn.x + (btn.w - totalW) / 2;
            int iconY = btn.y + (btn.h - 7) / 2;

            if (btn.icon != null) {
                switch (btn.icon) {
                    case PLAY -> VectorUi.drawPlayIcon(g, startX, iconY, btn.textColor);
                    case CHECK -> VectorUi.drawCheckIcon(g, startX, iconY, btn.textColor);
                    case SAVE -> VectorUi.drawSaveIcon(g, startX, iconY, btn.textColor);
                    case PLUS -> VectorUi.drawPlusIcon(g, startX, iconY, btn.textColor);
                    case TRASH -> VectorUi.drawTrashIcon(g, startX, iconY, btn.textColor);
                    case CLOSE -> VectorUi.drawCloseIcon(g, startX + 1, iconY, btn.textColor);
                }
            }
            if (!btn.label.isEmpty()) {
                g.text(this.font, btn.label, startX + iconW, btn.y + (btn.h - 8) / 2 + 1, btn.textColor, false);
            }
        }

        // C11 pill badge if space permits on top bar
        int rightEdge = this.width - 36;
        int lastBtnRight = toolbarButtons.size() >= 2
                ? toolbarButtons.get(toolbarButtons.size() - 2).x + toolbarButtons.get(toolbarButtons.size() - 2).w + 8
                : 300;
        if (rightEdge - lastBtnRight > 72) {
            String badge = "ISO C11";
            int bw = this.font.width(badge) + 12;
            int bx = rightEdge - bw;
            VectorUi.fillCard(g, bx, 8, bw, 16, 4, 0xFF172554, 0xFF2563EB);
            g.text(this.font, badge, bx + 6, 12, 0xFF93C5FD, false);
        }

        // 3. Left Explorer Card
        VectorUi.fillCard(g, sidebarX, sidebarY, sidebarW, sidebarH, 5, BG_SURFACE, BORDER_SUBTLE);
        g.text(this.font, "EXPLORER", sidebarX + 8, sidebarY + 6, 0xFF64748B, false);
        g.fill(sidebarX + 1, sidebarY + 18, sidebarX + sidebarW - 1, sidebarY + 19, BORDER_SUBTLE);

        int maxVisibleFiles = Math.max(1, (sidebarH - 24) / 15);
        for (int i = 0; i < maxVisibleFiles && (i + fileScroll) < files.size(); i++) {
            String f = files.get(i + fileScroll);
            int fy = sidebarY + 22 + i * 15;
            boolean selected = f.equals(currentFileName);
            boolean hovered = mouseX >= sidebarX + 4 && mouseX <= sidebarX + sidebarW - 8
                    && mouseY >= fy && mouseY < fy + 14;
            if (selected) {
                VectorUi.fillRoundedRect(g, sidebarX + 4, fy, sidebarW - 10, 14, 3, 0xFF1E3A8A);
                g.fill(sidebarX + 4, fy + 2, sidebarX + 6, fy + 12, ACCENT_BLUE);
            } else if (hovered) {
                VectorUi.fillRoundedRect(g, sidebarX + 4, fy, sidebarW - 10, 14, 3, 0xFF1E2433);
            }
            VectorUi.drawFileBadge(g, sidebarX + 9, fy + 3, selected ? 0xFF60A5FA : 0xFF475569);
            String display = this.font.plainSubstrByWidth(f, sidebarW - 26);
            g.text(this.font, display, sidebarX + 19, fy + 3, selected ? 0xFFFFFFFF : 0xFFCBD5E1, false);
        }
        VectorUi.drawScrollbar(g, sidebarX + sidebarW - 5, sidebarY + 22, 3, sidebarH - 26,
                files.size(), maxVisibleFiles, fileScroll);

        // 4. Center Code Editor Card
        VectorUi.fillCard(g, editorX, editorY, editorW, editorH, 5, BG_EDITOR,
                editorFocused ? BORDER_ACTIVE : BORDER_SUBTLE);

        // Editor tab strip
        g.fill(editorX + 1, editorY + 1, editorX + editorW - 1, editorY + 18, BG_SURFACE);
        g.fill(editorX + 1, editorY + 18, editorX + editorW - 1, editorY + 19, BORDER_SUBTLE);

        // Active file tab pill
        String tabName = currentFileName == null || currentFileName.isBlank() ? "untitled.c" : currentFileName;
        int tabW = Math.min(editorW / 2, this.font.width(tabName) + 22);
        VectorUi.fillRoundedRect(g, editorX + 4, editorY + 3, tabW, 14, 3, BG_EDITOR);
        g.fill(editorX + 6, editorY + 3, editorX + tabW, editorY + 4, ACCENT_BLUE);
        VectorUi.drawFileBadge(g, editorX + 8, editorY + 5, 0xFF60A5FA);
        g.text(this.font, this.font.plainSubstrByWidth(tabName, tabW - 18), editorX + 18, editorY + 6, 0xFFF8FAFC, false);

        // Status pill on right of editor header
        String statusTrim = this.font.plainSubstrByWidth(statusText, Math.max(40, editorW - tabW - 20));
        g.text(this.font, statusTrim, editorX + editorW - this.font.width(statusTrim) - 8, editorY + 6, statusColor, false);

        // Gutter background
        int codeTop = editorY + 20;
        int codeHeight = editorH - 22;
        int visibleLines = Math.max(1, codeHeight / LINE_HEIGHT);
        g.fill(editorX + 1, codeTop, editorX + GUTTER_WIDTH, editorY + editorH - 1, BG_GUTTER);
        g.fill(editorX + GUTTER_WIDTH, codeTop, editorX + GUTTER_WIDTH + 1, editorY + editorH - 1, BORDER_SUBTLE);

        // Selection bounds
        boolean hasSel = hasSelection();
        int sStartLine = selStartLine();
        int sStartCol = selStartCol();
        int sEndLine = selEndLine();
        int sEndCol = selEndCol();

        g.enableScissor(editorX + 1, codeTop, editorX + editorW - 6, editorY + editorH - 2);
        for (int i = 0; i < visibleLines && (i + editorScrollLine) < codeLines.size(); i++) {
            int lineIdx = i + editorScrollLine;
            int lineNum = lineIdx + 1;
            int y = codeTop + i * LINE_HEIGHT;
            String lineText = codeLines.get(lineIdx);
            int textStartX = editorX + GUTTER_WIDTH + 6;

            // Active / error line highlight
            if (errorLines.contains(lineNum)) {
                g.fill(editorX + GUTTER_WIDTH + 1, y, editorX + editorW - 6, y + LINE_HEIGHT, 0x44EF4444);
            } else if (lineIdx == cursorLine && editorFocused) {
                g.fill(editorX + GUTTER_WIDTH + 1, y, editorX + editorW - 6, y + LINE_HEIGHT, 0xFF1A2030);
            }

            // Selection highlight for this line
            if (hasSel && lineIdx >= sStartLine && lineIdx <= sEndLine) {
                int c0 = (lineIdx == sStartLine) ? Math.min(sStartCol, lineText.length()) : 0;
                int c1 = (lineIdx == sEndLine) ? Math.min(sEndCol, lineText.length()) : lineText.length();
                int sx0 = textStartX + this.font.width(lineText.substring(0, c0));
                int sx1 = textStartX + this.font.width(lineText.substring(0, c1));
                if (lineIdx < sEndLine) {
                    sx1 += 5; // indicate newline selection
                }
                if (sx1 > sx0) {
                    g.fill(sx0, y, sx1, y + LINE_HEIGHT, SELECTION_BG);
                }
            }

            // Line number
            String numStr = Integer.toString(lineNum);
            int numColor = errorLines.contains(lineNum) ? 0xFFF87171
                    : (lineIdx == cursorLine ? 0xFFE2E8F0 : 0xFF475569);
            g.text(this.font, numStr, editorX + GUTTER_WIDTH - this.font.width(numStr) - 5, y + 1, numColor, false);

            // C11 Syntax-highlighted code
            int tx = textStartX;
            for (C11SyntaxHighlighter.Span span : C11SyntaxHighlighter.highlightLine(lineText)) {
                g.text(this.font, span.text(), tx, y + 1, span.color(), false);
                tx += this.font.width(span.text());
            }

            // Crisp blinking caret
            if (editorFocused && lineIdx == cursorLine && (System.currentTimeMillis() / 480L) % 2L == 0L) {
                int safeCol = Math.min(cursorCol, lineText.length());
                int cx = textStartX + this.font.width(lineText.substring(0, safeCol));
                g.fill(cx, y, cx + 1, y + LINE_HEIGHT - 1, 0xFF60A5FA);
            }
        }
        g.disableScissor();

        VectorUi.drawScrollbar(g, editorX + editorW - 5, codeTop + 2, 3, codeHeight - 4,
                codeLines.size(), visibleLines, editorScrollLine);

        // 5. Console Card
        VectorUi.fillCard(g, consoleX, consoleY, consoleW, consoleH, 5, BG_CONSOLE, BORDER_SUBTLE);
        g.fill(consoleX + 1, consoleY + 1, consoleX + consoleW - 1, consoleY + 21, BG_SURFACE);
        g.fill(consoleX + 1, consoleY + 21, consoleX + consoleW - 1, consoleY + 22, BORDER_SUBTLE);
        g.text(this.font, "STDIN", consoleX + 8, consoleY + 7, 0xFF60A5FA, false);

        int conTop = consoleY + 24;
        int conVisible = Math.max(1, (consoleH - 28) / LINE_HEIGHT);
        g.enableScissor(consoleX + 4, conTop, consoleX + consoleW - 8, consoleY + consoleH - 3);
        for (int i = 0; i < conVisible && (i + consoleScrollLine) < consoleLines.size(); i++) {
            ConsoleLine cl = consoleLines.get(i + consoleScrollLine);
            g.text(this.font, cl.text(), consoleX + 8, conTop + i * LINE_HEIGHT, cl.color(), false);
        }
        g.disableScissor();

        VectorUi.drawScrollbar(g, consoleX + consoleW - 5, conTop, 3, consoleH - 28,
                consoleLines.size(), conVisible, consoleScrollLine);

        // 6. Bottom VS-Code-style Status Bar
        int sbY = this.height - statusBarH;
        g.fill(0, sbY, this.width, this.height, 0xFF1D4ED8);
        String leftStatus = String.format("Ln %d, Col %d%s  •  %s",
                cursorLine + 1, cursorCol + 1,
                hasSel ? " (selected)" : "",
                compilerName);
        g.text(this.font, leftStatus, 10, sbY + 5, 0xFFFFFFFF, false);

        String shortcutsHint = "F5 Run  •  Ctrl+S Save  •  Ctrl+A/C/X/V  •  Ctrl+Z/Y  •  Ctrl+D  •  Ctrl+/";
        int hw = this.font.width(shortcutsHint);
        if (this.width - hw - 12 > this.font.width(leftStatus) + 20) {
            g.text(this.font, shortcutsHint, this.width - hw - 10, sbY + 5, 0xFFDBEAFE, false);
        }

        // Render EditBoxes (filename + stdin)
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    // ==================== MOUSE INTERACTION ====================

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();

        // 1. Custom vector toolbar buttons
        for (VectorButton btn : toolbarButtons) {
            if (btn.contains(mx, my)) {
                btn.action.run();
                return true;
            }
        }

        // 2. Sidebar file list
        if (mx >= sidebarX && mx <= sidebarX + sidebarW && my >= sidebarY + 20 && my <= sidebarY + sidebarH) {
            int idx = fileScroll + (int) ((my - (sidebarY + 22)) / 15);
            if (idx >= 0 && idx < files.size()) {
                loadFile(files.get(idx));
                return true;
            }
        }

        // 3. Code editor click / double-click word select / shift-click select
        if (mx >= editorX && mx <= editorX + editorW && my >= editorY + 20 && my <= editorY + editorH) {
            focusEditor();
            int clickedLine = editorScrollLine + (int) ((my - (editorY + 20)) / LINE_HEIGHT);
            int targetLine = Math.max(0, Math.min(clickedLine, codeLines.size() - 1));
            String line = codeLines.get(targetLine);
            int relX = (int) mx - (editorX + GUTTER_WIDTH + 6);
            int targetCol = findColAtX(line, relX);

            if (doubleClick) {
                selectWordAt(targetLine, targetCol);
                draggingSelection = false;
            } else if (event.hasShiftDown()) {
                cursorLine = targetLine;
                cursorCol = targetCol;
                draggingSelection = true;
            } else {
                cursorLine = targetLine;
                cursorCol = targetCol;
                clearSelection();
                draggingSelection = true;
            }
            return true;
        }

        // 4. EditBoxes (filename / stdin)
        editorFocused = false;
        Minecraft.getInstance().onTextInputFocusChange(editorInputTarget, false);
        draggingSelection = false;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingSelection && editorFocused) {
            int clickedLine = editorScrollLine + (int) ((event.y() - (editorY + 20)) / LINE_HEIGHT);
            cursorLine = Math.max(0, Math.min(clickedLine, codeLines.size() - 1));
            String line = codeLines.get(cursorLine);
            int relX = (int) event.x() - (editorX + GUTTER_WIDTH + 6);
            cursorCol = findColAtX(line, relX);
            ensureCursorVisible();
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingSelection = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int delta = scrollY > 0 ? -3 : 3;
        if (mouseX >= editorX && mouseX <= editorX + editorW && mouseY >= editorY && mouseY <= editorY + editorH) {
            editorScrollLine = Math.max(0, Math.min(editorScrollLine + delta, Math.max(0, codeLines.size() - 1)));
            return true;
        }
        if (mouseX >= consoleX && mouseX <= consoleX + consoleW && mouseY >= consoleY && mouseY <= consoleY + consoleH) {
            consoleScrollLine = Math.max(0, Math.min(consoleScrollLine + delta, Math.max(0, consoleLines.size() - 1)));
            return true;
        }
        if (mouseX >= sidebarX && mouseX <= sidebarX + sidebarW && mouseY >= sidebarY && mouseY <= sidebarY + sidebarH) {
            fileScroll = Math.max(0, Math.min(fileScroll + (scrollY > 0 ? -1 : 1), Math.max(0, files.size() - 1)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // ==================== KEYBOARD & FULL IDE SHORTCUTS ====================

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        boolean ctrl = event.hasControlDown();
        boolean shift = event.hasShiftDown();
        boolean alt = event.hasAltDown();

        // Global IDE shortcuts (work even when filename/stdin EditBox is focused)
        if (key == InputConstants.KEY_F5 || (ctrl && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER))) {
            triggerCompile(false);
            focusEditor();
            return true;
        }
        if (key == InputConstants.KEY_F6 || (ctrl && shift && key == InputConstants.KEY_B)) {
            triggerCompile(true);
            focusEditor();
            return true;
        }
        if (ctrl && key == InputConstants.KEY_S) {
            triggerSave();
            focusEditor();
            return true;
        }
        if (ctrl && key == InputConstants.KEY_N) {
            createNewFile();
            return true;
        }
        if (event.isEscape()) {
            if (!editorFocused) {
                focusEditor();
                return true;
            }
            if (hasSelection()) {
                clearSelection();
                return true;
            }
            onClose();
            return true;
        }

        if (!editorFocused) {
            // Pressing Enter in filename box jumps straight into the editor!
            if (fileNameBox != null && fileNameBox.isFocused()
                    && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER)) {
                focusEditor();
                return true;
            }
            return super.keyPressed(event);
        }

        // ---- Selection & Clipboard shortcuts ----
        if (event.isSelectAll() || (ctrl && key == InputConstants.KEY_A)) {
            selAnchorLine = 0;
            selAnchorCol = 0;
            cursorLine = codeLines.size() - 1;
            cursorCol = codeLines.get(cursorLine).length();
            return true;
        }
        if (event.isCopy() || (ctrl && key == InputConstants.KEY_C)) {
            String text = hasSelection() ? getSelectedText() : (codeLines.get(cursorLine) + "\n");
            this.minecraft.keyboardHandler.setClipboard(text);
            statusText = hasSelection() ? "Copied selection" : "Copied line";
            statusColor = 0xFF93C5FD;
            return true;
        }
        if (event.isCut() || (ctrl && key == InputConstants.KEY_X)) {
            pushUndo();
            if (hasSelection()) {
                this.minecraft.keyboardHandler.setClipboard(getSelectedText());
                deleteSelectionInternal();
            } else {
                this.minecraft.keyboardHandler.setClipboard(codeLines.get(cursorLine) + "\n");
                if (codeLines.size() == 1) {
                    codeLines.set(0, "");
                    cursorCol = 0;
                } else {
                    codeLines.remove(cursorLine);
                    cursorLine = Math.min(cursorLine, codeLines.size() - 1);
                    cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
                }
                clearSelection();
            }
            ensureCursorVisible();
            return true;
        }
        if (event.isPaste() || (ctrl && key == InputConstants.KEY_V)) {
            String clip = this.minecraft.keyboardHandler.getClipboard();
            if (clip != null && !clip.isEmpty()) {
                pushUndo();
                if (hasSelection()) {
                    deleteSelectionInternal();
                }
                insertStringAtCursorInternal(clip);
            }
            return true;
        }

        // ---- Undo / Redo ----
        if (ctrl && key == InputConstants.KEY_Z) {
            if (shift) {
                redo();
            } else {
                undo();
            }
            return true;
        }
        if (ctrl && key == InputConstants.KEY_Y) {
            redo();
            return true;
        }

        // ---- Power IDE shortcuts ----
        // Ctrl+D: Duplicate line or selection
        if (ctrl && key == InputConstants.KEY_D) {
            pushUndo();
            if (hasSelection()) {
                String sel = getSelectedText();
                int endL = selEndLine();
                int endC = selEndCol();
                cursorLine = endL;
                cursorCol = endC;
                clearSelection();
                insertStringAtCursorInternal(sel);
            } else {
                String cur = codeLines.get(cursorLine);
                codeLines.add(cursorLine + 1, cur);
                cursorLine++;
                clearSelection();
            }
            ensureCursorVisible();
            return true;
        }

        // Ctrl+/: Toggle // comment on current line or selected lines
        if (ctrl && key == InputConstants.KEY_SLASH) {
            toggleLineComments();
            return true;
        }

        // Alt+Up / Alt+Down: Move current line up/down
        if (alt && event.isUp()) {
            if (cursorLine > 0) {
                pushUndo();
                String cur = codeLines.remove(cursorLine);
                cursorLine--;
                codeLines.add(cursorLine, cur);
                clearSelection();
                ensureCursorVisible();
            }
            return true;
        }
        if (alt && event.isDown()) {
            if (cursorLine + 1 < codeLines.size()) {
                pushUndo();
                String cur = codeLines.remove(cursorLine);
                cursorLine++;
                codeLines.add(cursorLine, cur);
                clearSelection();
                ensureCursorVisible();
            }
            return true;
        }

        // ---- Navigation (with Shift selection & Ctrl word jump) ----
        if (event.isLeft()) {
            if (!shift && hasSelection()) {
                int sl = selStartLine();
                int sc = selStartCol();
                cursorLine = sl;
                cursorCol = sc;
                clearSelection();
            } else {
                if (ctrl) {
                    moveWordLeft();
                } else if (cursorCol > 0) {
                    cursorCol--;
                } else if (cursorLine > 0) {
                    cursorLine--;
                    cursorCol = codeLines.get(cursorLine).length();
                }
                if (!shift) clearSelection();
            }
            ensureCursorVisible();
            return true;
        }
        if (event.isRight()) {
            if (!shift && hasSelection()) {
                int el = selEndLine();
                int ec = selEndCol();
                cursorLine = el;
                cursorCol = ec;
                clearSelection();
            } else {
                if (ctrl) {
                    moveWordRight();
                } else {
                    String cur = codeLines.get(cursorLine);
                    if (cursorCol < cur.length()) {
                        cursorCol++;
                    } else if (cursorLine + 1 < codeLines.size()) {
                        cursorLine++;
                        cursorCol = 0;
                    }
                }
                if (!shift) clearSelection();
            }
            ensureCursorVisible();
            return true;
        }
        if (event.isUp()) {
            if (cursorLine > 0) {
                cursorLine--;
                cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
            } else {
                cursorCol = 0;
            }
            if (!shift) clearSelection();
            ensureCursorVisible();
            return true;
        }
        if (event.isDown()) {
            if (cursorLine + 1 < codeLines.size()) {
                cursorLine++;
                cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
            } else {
                cursorCol = codeLines.get(cursorLine).length();
            }
            if (!shift) clearSelection();
            ensureCursorVisible();
            return true;
        }

        switch (key) {
            case InputConstants.KEY_HOME -> {
                if (ctrl) {
                    cursorLine = 0;
                    cursorCol = 0;
                } else {
                    String cur = codeLines.get(cursorLine);
                    int firstNonWs = leadingSpaces(cur).length();
                    cursorCol = (cursorCol == firstNonWs) ? 0 : firstNonWs;
                }
                if (!shift) clearSelection();
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_END -> {
                if (ctrl) {
                    cursorLine = codeLines.size() - 1;
                }
                cursorCol = codeLines.get(cursorLine).length();
                if (!shift) clearSelection();
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_PAGEUP -> {
                int step = Math.max(1, (editorH - 22) / LINE_HEIGHT - 2);
                cursorLine = Math.max(0, cursorLine - step);
                cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
                if (!shift) clearSelection();
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_PAGEDOWN -> {
                int step = Math.max(1, (editorH - 22) / LINE_HEIGHT - 2);
                cursorLine = Math.min(codeLines.size() - 1, cursorLine + step);
                cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
                if (!shift) clearSelection();
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                pushUndo();
                if (hasSelection()) {
                    deleteSelectionInternal();
                }
                String cur = codeLines.get(cursorLine);
                int safeCol = Math.min(cursorCol, cur.length());
                String before = cur.substring(0, safeCol);
                String after = cur.substring(safeCol);
                String indent = leadingSpaces(before);
                if (before.trim().endsWith("{")) {
                    indent += "    ";
                }
                codeLines.set(cursorLine, before);
                codeLines.add(cursorLine + 1, indent + after);
                cursorLine++;
                cursorCol = indent.length();
                clearSelection();
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_TAB -> {
                pushUndo();
                if (hasSelection() && selStartLine() != selEndLine()) {
                    indentSelectedLines(shift);
                } else if (shift) {
                    unindentLine(cursorLine);
                } else {
                    if (hasSelection()) {
                        deleteSelectionInternal();
                    }
                    insertStringAtCursorInternal("    ");
                }
                return true;
            }
            case InputConstants.KEY_BACKSPACE -> {
                pushUndo();
                if (hasSelection()) {
                    deleteSelectionInternal();
                } else if (ctrl) {
                    int origLine = cursorLine;
                    int origCol = cursorCol;
                    moveWordLeft();
                    selAnchorLine = origLine;
                    selAnchorCol = origCol;
                    deleteSelectionInternal();
                } else if (cursorCol > 0) {
                    String cur = codeLines.get(cursorLine);
                    codeLines.set(cursorLine, cur.substring(0, cursorCol - 1) + cur.substring(cursorCol));
                    cursorCol--;
                    clearSelection();
                } else if (cursorLine > 0) {
                    String cur = codeLines.remove(cursorLine);
                    cursorLine--;
                    String prev = codeLines.get(cursorLine);
                    cursorCol = prev.length();
                    codeLines.set(cursorLine, prev + cur);
                    clearSelection();
                }
                ensureCursorVisible();
                return true;
            }
            case InputConstants.KEY_DELETE -> {
                pushUndo();
                if (hasSelection()) {
                    deleteSelectionInternal();
                } else if (ctrl) {
                    int origLine = cursorLine;
                    int origCol = cursorCol;
                    moveWordRight();
                    selAnchorLine = origLine;
                    selAnchorCol = origCol;
                    deleteSelectionInternal();
                } else {
                    String cur = codeLines.get(cursorLine);
                    if (cursorCol < cur.length()) {
                        codeLines.set(cursorLine, cur.substring(0, cursorCol) + cur.substring(cursorCol + 1));
                    } else if (cursorLine + 1 < codeLines.size()) {
                        String next = codeLines.remove(cursorLine + 1);
                        codeLines.set(cursorLine, cur + next);
                    }
                    clearSelection();
                }
                ensureCursorVisible();
                return true;
            }
            default -> {
                return super.keyPressed(event);
            }
        }
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (!editorFocused) {
            return super.charTyped(event);
        }
        if (event.isAllowedChatCharacter()) {
            pushUndo();
            if (hasSelection()) {
                deleteSelectionInternal();
            }
            insertStringAtCursorInternal(event.codepointAsString());
            return true;
        }
        return false;
    }

    // ==================== SELECTION / EDITING / UNDO HELPERS ====================

    private boolean hasSelection() {
        return cursorLine != selAnchorLine || cursorCol != selAnchorCol;
    }

    private void clearSelection() {
        selAnchorLine = cursorLine;
        selAnchorCol = cursorCol;
    }

    private int selStartLine() {
        return Math.min(cursorLine, selAnchorLine);
    }

    private int selEndLine() {
        return Math.max(cursorLine, selAnchorLine);
    }

    private int selStartCol() {
        if (cursorLine == selAnchorLine) return Math.min(cursorCol, selAnchorCol);
        return cursorLine < selAnchorLine ? cursorCol : selAnchorCol;
    }

    private int selEndCol() {
        if (cursorLine == selAnchorLine) return Math.max(cursorCol, selAnchorCol);
        return cursorLine > selAnchorLine ? cursorCol : selAnchorCol;
    }

    private String getSelectedText() {
        if (!hasSelection()) return "";
        int sl = selStartLine(), sc = selStartCol();
        int el = selEndLine(), ec = selEndCol();
        if (sl == el) {
            String line = codeLines.get(sl);
            return line.substring(Math.min(sc, line.length()), Math.min(ec, line.length()));
        }
        StringBuilder sb = new StringBuilder();
        String first = codeLines.get(sl);
        sb.append(first.substring(Math.min(sc, first.length()))).append('\n');
        for (int i = sl + 1; i < el; i++) {
            sb.append(codeLines.get(i)).append('\n');
        }
        String last = codeLines.get(el);
        sb.append(last, 0, Math.min(ec, last.length()));
        return sb.toString();
    }

    private void deleteSelectionInternal() {
        if (!hasSelection()) return;
        int sl = selStartLine(), sc = selStartCol();
        int el = selEndLine(), ec = selEndCol();
        String first = codeLines.get(sl);
        String last = codeLines.get(el);
        String merged = first.substring(0, Math.min(sc, first.length()))
                + last.substring(Math.min(ec, last.length()));
        codeLines.set(sl, merged);
        for (int i = el; i > sl; i--) {
            codeLines.remove(i);
        }
        cursorLine = sl;
        cursorCol = sc;
        clearSelection();
    }

    private void insertStringAtCursorInternal(String text) {
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n").replace("\t", "    ");
        String[] parts = normalized.split("\n", -1);
        String cur = codeLines.get(cursorLine);
        int safeCol = Math.min(cursorCol, cur.length());
        String before = cur.substring(0, safeCol);
        String after = cur.substring(safeCol);

        if (parts.length == 1) {
            codeLines.set(cursorLine, before + parts[0] + after);
            cursorCol = safeCol + parts[0].length();
        } else {
            codeLines.set(cursorLine, before + parts[0]);
            for (int i = 1; i < parts.length - 1; i++) {
                codeLines.add(cursorLine + i, parts[i]);
            }
            codeLines.add(cursorLine + parts.length - 1, parts[parts.length - 1] + after);
            cursorLine += parts.length - 1;
            cursorCol = parts[parts.length - 1].length();
        }
        clearSelection();
        ensureCursorVisible();
    }

    private void pushUndo() {
        undoStack.push(new EditorSnapshot(new ArrayList<>(codeLines), cursorLine, cursorCol, selAnchorLine, selAnchorCol));
        while (undoStack.size() > MAX_UNDO) {
            undoStack.removeLast();
        }
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.push(new EditorSnapshot(new ArrayList<>(codeLines), cursorLine, cursorCol, selAnchorLine, selAnchorCol));
        applySnapshot(undoStack.pop());
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(new EditorSnapshot(new ArrayList<>(codeLines), cursorLine, cursorCol, selAnchorLine, selAnchorCol));
        applySnapshot(redoStack.pop());
    }

    private void applySnapshot(EditorSnapshot snap) {
        codeLines.clear();
        codeLines.addAll(snap.lines);
        if (codeLines.isEmpty()) codeLines.add("");
        cursorLine = Math.max(0, Math.min(snap.cursorLine, codeLines.size() - 1));
        cursorCol = Math.max(0, Math.min(snap.cursorCol, codeLines.get(cursorLine).length()));
        selAnchorLine = Math.max(0, Math.min(snap.anchorLine, codeLines.size() - 1));
        selAnchorCol = Math.max(0, Math.min(snap.anchorCol, codeLines.get(selAnchorLine).length()));
        ensureCursorVisible();
    }

    private void toggleLineComments() {
        pushUndo();
        int sl = hasSelection() ? selStartLine() : cursorLine;
        int el = hasSelection() ? selEndLine() : cursorLine;
        boolean allCommented = true;
        for (int i = sl; i <= el; i++) {
            String trimmed = codeLines.get(i).trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("//")) {
                allCommented = false;
                break;
            }
        }
        for (int i = sl; i <= el; i++) {
            String line = codeLines.get(i);
            if (allCommented) {
                int idx = line.indexOf("//");
                if (idx >= 0) {
                    int cut = (idx + 2 < line.length() && line.charAt(idx + 2) == ' ') ? 3 : 2;
                    codeLines.set(i, line.substring(0, idx) + line.substring(idx + cut));
                }
            } else {
                String indent = leadingSpaces(line);
                codeLines.set(i, indent + "// " + line.substring(indent.length()));
            }
        }
        cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
        selAnchorCol = Math.min(selAnchorCol, codeLines.get(selAnchorLine).length());
    }

    private void indentSelectedLines(boolean unindent) {
        int sl = selStartLine();
        int el = selEndLine();
        for (int i = sl; i <= el; i++) {
            if (unindent) {
                unindentLine(i);
            } else {
                codeLines.set(i, "    " + codeLines.get(i));
            }
        }
        cursorCol = Math.min(cursorCol, codeLines.get(cursorLine).length());
        selAnchorCol = Math.min(selAnchorCol, codeLines.get(selAnchorLine).length());
    }

    private void unindentLine(int idx) {
        String line = codeLines.get(idx);
        int remove = 0;
        while (remove < 4 && remove < line.length() && line.charAt(remove) == ' ') {
            remove++;
        }
        if (remove > 0) {
            codeLines.set(idx, line.substring(remove));
            if (idx == cursorLine) {
                cursorCol = Math.max(0, cursorCol - remove);
            }
        }
    }

    private void selectWordAt(int lineIdx, int col) {
        String line = codeLines.get(lineIdx);
        if (line.isEmpty()) {
            cursorLine = lineIdx;
            cursorCol = 0;
            clearSelection();
            return;
        }
        int pos = Math.min(col, line.length() - 1);
        int start = pos;
        int end = pos + 1;
        if (isWordChar(line.charAt(pos))) {
            while (start > 0 && isWordChar(line.charAt(start - 1))) start--;
            while (end < line.length() && isWordChar(line.charAt(end))) end++;
        }
        selAnchorLine = lineIdx;
        selAnchorCol = start;
        cursorLine = lineIdx;
        cursorCol = end;
    }

    private void moveWordLeft() {
        if (cursorCol == 0) {
            if (cursorLine > 0) {
                cursorLine--;
                cursorCol = codeLines.get(cursorLine).length();
            }
            return;
        }
        String line = codeLines.get(cursorLine);
        int c = cursorCol - 1;
        while (c > 0 && Character.isWhitespace(line.charAt(c))) c--;
        if (isWordChar(line.charAt(c))) {
            while (c > 0 && isWordChar(line.charAt(c - 1))) c--;
        }
        cursorCol = c;
    }

    private void moveWordRight() {
        String line = codeLines.get(cursorLine);
        if (cursorCol >= line.length()) {
            if (cursorLine + 1 < codeLines.size()) {
                cursorLine++;
                cursorCol = 0;
            }
            return;
        }
        int c = cursorCol;
        if (isWordChar(line.charAt(c))) {
            while (c < line.length() && isWordChar(line.charAt(c))) c++;
        } else {
            c++;
        }
        while (c < line.length() && Character.isWhitespace(line.charAt(c))) c++;
        cursorCol = c;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private void ensureCursorVisible() {
        int visibleLines = Math.max(1, (editorH - 22) / LINE_HEIGHT);
        if (cursorLine < editorScrollLine) {
            editorScrollLine = cursorLine;
        } else if (cursorLine >= editorScrollLine + visibleLines) {
            editorScrollLine = cursorLine - visibleLines + 1;
        }
    }

    private int findColAtX(String line, int relX) {
        if (relX <= 0) return 0;
        for (int i = 1; i <= line.length(); i++) {
            int w = this.font.width(line.substring(0, i));
            int prevW = this.font.width(line.substring(0, i - 1));
            if (relX < (prevW + w) / 2) {
                return i - 1;
            }
        }
        return line.length();
    }

    private static String leadingSpaces(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return s.substring(0, i);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
