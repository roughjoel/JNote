package com.jnote.markdown;

import com.jnote.model.NoteFormat;
import com.jnote.model.OpenDocument;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodHighlight;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.util.Duration;
import netscape.javascript.JSObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives the WebView with real JavaFX input events (Event.fireEvent on the
 * WebView node) so WebKit's native editing engine performs every edit,
 * including IME composition. MarkdownEditorWebViewIT covers the synthetic
 * JS-event paths; the regressions guarded here (todo items destroyed while the
 * editor root is temporarily contenteditable) only reproduce with real input.
 *
 * <p>The IT suffix keeps these UI tests out of the default Surefire run.
 * Execute explicitly with {@code mvn -Dtest=MarkdownEditorRealInputIT test}
 * on a desktop session.</p>
 */
public class MarkdownEditorRealInputIT {
    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestBootstrap.ensureStarted();
    }

    @Test
    void keepsListEditingIsolatedWhenTypingStartsBeforeMouseRelease() throws Exception {
        // The shared-selection mode engaged by mousedown must be restored before
        // any edit executes, even when no mouseup ever reaches the page.
        EditorState state = runScenario("# Section\n", List.of(
                clickLastUnit(),
                typeText("-"),
                typeSpace(),
                pressLastUnitWithoutRelease(),
                imeCompose("c"),
                imeCompose("ce"),
                imeCompose("测试"),
                imeCommit("测试"),
                typeEnter()));

        assertEquals("# Section\n- 测试\n- ", state.markdown(), state.toString());
        assertEquals(2, state.listCount(), state.toString());
        assertTrue(state.allItemsHaveBullets(), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
        assertTrue(state.hasOnlyManagedTopLevelBlocks(), state.toString());
    }

    @Test
    void keepsImeListEditingStableAfterMouseCaretPlacement() throws Exception {
        EditorState state = runScenario("# Section\n", List.of(
                clickLastUnit(),
                typeText("-"),
                typeSpace(),
                imeCompose("ce"),
                imeCommit("测试"),
                typeEnter(),
                imeCompose("dier"),
                imeCommit("第二行")));

        assertEquals("# Section\n- 测试\n- 第二行", state.markdown(), state.toString());
        assertEquals(2, state.listCount(), state.toString());
        assertTrue(state.allItemsHaveBullets(), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
        assertTrue(state.hasOnlyManagedTopLevelBlocks(), state.toString());
    }

    @Test
    void convertsMarkerTypedBeforeExistingImeTextIntoAList() throws Exception {
        // 情况二: text first, then "- " at the start of the line, then more lines.
        EditorState state = runScenario("# Section\n", List.of(
                clickLastUnit(),
                imeCommit("测试"),
                typeHome(),
                typeText("-"),
                typeSpace(),
                typeEnter(),
                imeCommit("测试"),
                typeEnter()));

        assertEquals("# Section\n- 测试\n- 测试\n- ", state.markdown(), state.toString());
        assertEquals(3, state.listCount(), state.toString());
        assertTrue(state.allItemsHaveBullets(), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
        assertTrue(state.hasOnlyManagedTopLevelBlocks(), state.toString());
    }

    @Test
    void extendsARealShiftArrowSelectionIntoTheNextBlockAndRestoresIsolation() throws Exception {
        // event.key is empty in this WebKit, so the keyboard branch must engage
        // from the keyCode alone; typing afterwards must restore isolation first.
        boolean[] sharedDuringSelection = {false};
        EditorState state = runScenario("第一行\n第二行", List.of(
                clickFirstUnit(),
                (webView, engine) -> {
                    Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_PRESSED,
                            KeyEvent.CHAR_UNDEFINED, "", KeyCode.DOWN, true, false, false, false));
                    sharedDuringSelection[0] = "true".equals(String.valueOf(engine.executeScript(
                            "document.querySelector('.markdown-editor').getAttribute('contenteditable')")));
                    Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_RELEASED,
                            KeyEvent.CHAR_UNDEFINED, "", KeyCode.DOWN, true, false, false, false));
                }));

        assertTrue(sharedDuringSelection[0], state.toString());
        assertTrue(state.selectionSpansBlocks(), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
    }

    @Test
    void confinesCrossBlockSelectionHighlightToThePage() throws Exception {
        // Without a selection root on .page, WebKit paints the gaps between
        // selected blocks at body level: full-viewport bars leaking past the
        // page border (regression reported after the cross-block selection fix).
        CompletableFuture<double[]> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            Stage stage = new Stage();
            WebView webView = new WebView();
            WebEngine engine = webView.getEngine();
            // Wider than .page's max-width so the page is centered with free
            // space on both sides, where leaking selection bars become visible.
            stage.setScene(new Scene(webView, 1200, 520));
            stage.setOpacity(0.02);
            stage.setAlwaysOnTop(true);
            stage.show();

            engine.getLoadWorker().stateProperty().addListener((observable, oldState, newState) -> {
                if (newState != javafx.concurrent.Worker.State.SUCCEEDED) {
                    return;
                }
                JSObject window = (JSObject) engine.executeScript("window");
                window.setMember("javaBridge", new TestEditorBridge(webView, engine));
                Timeline timeline = new Timeline();
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(150), event -> {
                    stage.toFront();
                    stage.requestFocus();
                    webView.requestFocus();
                }));
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(400), event -> {
                    double[] from = unitCenter(engine, "0");
                    fireMouse(webView, MouseEvent.MOUSE_PRESSED, from[0], from[1], true);
                }));
                for (int step = 1; step <= 4; step++) {
                    int index = step;
                    timeline.getKeyFrames().add(new KeyFrame(Duration.millis(400 + step * 80L), event -> {
                        double[] from = unitCenter(engine, "0");
                        double[] to = unitCenter(engine, "units.length - 2");
                        double x = from[0] + (to[0] - from[0]) * index / 4 + 40;
                        double y = from[1] + (to[1] - from[1]) * index / 4;
                        fireMouse(webView, MouseEvent.MOUSE_DRAGGED, x, y, true);
                    }));
                }
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(820), event -> {
                    double[] to = unitCenter(engine, "units.length - 2");
                    fireMouse(webView, MouseEvent.MOUSE_RELEASED, to[0] + 40, to[1], false);
                }));
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(1400), event -> {
                    try {
                        String[] parts = String.valueOf(engine.executeScript(
                                "(function () {"
                                        + "const rect = document.querySelector('.page').getBoundingClientRect();"
                                        + "return rect.left + ',' + rect.right;"
                                        + "})()")).split(",");
                        double pageLeft = Double.parseDouble(parts[0]);
                        double pageRight = Double.parseDouble(parts[1]);
                        javafx.scene.image.WritableImage image = webView.snapshot(null, null);
                        double scale = image.getWidth() / Math.max(1, webView.getWidth());
                        javafx.scene.image.PixelReader reader = image.getPixelReader();
                        int inside = 0;
                        int leaked = 0;
                        for (int y = 0; y < (int) image.getHeight(); y++) {
                            for (int x = 0; x < (int) image.getWidth(); x++) {
                                javafx.scene.paint.Color color = reader.getColor(x, y);
                                boolean selectionBlue = color.getBlue() > 0.75
                                        && color.getRed() < 0.45
                                        && color.getGreen() > 0.3 && color.getGreen() < 0.75;
                                if (!selectionBlue) {
                                    continue;
                                }
                                if (x > (pageRight + 2) * scale || x < (pageLeft - 2) * scale) {
                                    leaked++;
                                } else {
                                    inside++;
                                }
                            }
                        }
                        result.complete(new double[]{inside, leaked});
                    } catch (Throwable error) {
                        result.completeExceptionally(error);
                    } finally {
                        stage.close();
                    }
                }));
                timeline.play();
            });

            engine.loadContent(new SimpleMarkdownRenderer().render(new OpenDocument(
                    Path.of("D:/Jnote/notes/selection-paint.md"), NoteFormat.MARKDOWN,
                    "# 后期\n记录软件状态 可投入使用-可优化\n可投入使用-无更多优化，开发暂完结\n- 测试\n- 测试\n- ")));
        });
        double[] pixels = result.get(30, TimeUnit.SECONDS);
        assertTrue(pixels[0] > 0, "expected a visible cross-block selection, painted=" + pixels[0]);
        assertTrue(pixels[1] == 0, "selection highlight leaked outside the page: " + pixels[1] + " px");
    }

    @FunctionalInterface
    private interface EditorAction {
        void accept(WebView webView, WebEngine engine);
    }

    private static final String UNIT_CENTER_SCRIPT = """
            (function () {
              const units = document.querySelectorAll(
                '.markdown-editor .body-copy, .markdown-editor .todo-item');
              const unit = units[%s];
              const rect = unit.getBoundingClientRect();
              return (rect.left + 8) + ',' + (rect.top + rect.height / 2);
            })()
            """;

    private static double[] unitCenter(WebEngine engine, String indexExpression) {
        String[] parts = String.valueOf(engine.executeScript(
                UNIT_CENTER_SCRIPT.formatted(indexExpression))).split(",");
        return new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1])};
    }

    private static EditorAction clickLastUnit() {
        return (webView, engine) -> {
            double[] point = unitCenter(engine, "units.length - 1");
            fireMouse(webView, MouseEvent.MOUSE_PRESSED, point[0], point[1], true);
            fireMouse(webView, MouseEvent.MOUSE_RELEASED, point[0], point[1], false);
            fireMouse(webView, MouseEvent.MOUSE_CLICKED, point[0], point[1], false);
        };
    }

    private static EditorAction clickFirstUnit() {
        return (webView, engine) -> {
            double[] point = unitCenter(engine, "0");
            fireMouse(webView, MouseEvent.MOUSE_PRESSED, point[0], point[1], true);
            fireMouse(webView, MouseEvent.MOUSE_RELEASED, point[0], point[1], false);
            fireMouse(webView, MouseEvent.MOUSE_CLICKED, point[0], point[1], false);
        };
    }

    private static EditorAction pressLastUnitWithoutRelease() {
        return (webView, engine) -> {
            double[] point = unitCenter(engine, "units.length - 1");
            fireMouse(webView, MouseEvent.MOUSE_PRESSED, point[0], point[1], true);
        };
    }

    private static void fireMouse(WebView webView, javafx.event.EventType<MouseEvent> type,
                                  double x, double y, boolean primaryDown) {
        Event.fireEvent(webView, new MouseEvent(type, x, y, x, y, MouseButton.PRIMARY, 1,
                false, false, false, false,
                primaryDown, false, false,
                false, false, true, null));
    }

    private static EditorAction typeText(String text) {
        return (webView, engine) -> {
            for (int index = 0; index < text.length(); index++) {
                String character = String.valueOf(text.charAt(index));
                KeyCode code = character.equals("-") ? KeyCode.MINUS : KeyCode.UNDEFINED;
                Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_PRESSED,
                        KeyEvent.CHAR_UNDEFINED, "", code, false, false, false, false));
                Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_TYPED,
                        character, "", KeyCode.UNDEFINED, false, false, false, false));
                Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_RELEASED,
                        KeyEvent.CHAR_UNDEFINED, "", code, false, false, false, false));
            }
        };
    }

    private static EditorAction typeSpace() {
        return typeKey(KeyCode.SPACE, " ");
    }

    private static EditorAction typeEnter() {
        return typeKey(KeyCode.ENTER, "\r");
    }

    private static EditorAction typeHome() {
        return typeKey(KeyCode.HOME, null);
    }

    private static EditorAction typeKey(KeyCode code, String character) {
        return (webView, engine) -> {
            Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_PRESSED,
                    KeyEvent.CHAR_UNDEFINED, "", code, false, false, false, false));
            if (character != null) {
                Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_TYPED,
                        character, "", KeyCode.UNDEFINED, false, false, false, false));
            }
            Event.fireEvent(webView, new KeyEvent(KeyEvent.KEY_RELEASED,
                    KeyEvent.CHAR_UNDEFINED, "", code, false, false, false, false));
        };
    }

    private static EditorAction imeCompose(String composed) {
        return (webView, engine) -> Event.fireEvent(webView, new InputMethodEvent(
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                List.of(new InputMethodTextRun(composed, InputMethodHighlight.SELECTED_RAW)),
                "", composed.length()));
    }

    private static EditorAction imeCommit(String committed) {
        return (webView, engine) -> Event.fireEvent(webView, new InputMethodEvent(
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                List.of(), committed, 0));
    }

    private static EditorState runScenario(String markdown, List<EditorAction> actions) throws Exception {
        CompletableFuture<EditorState> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            Stage stage = new Stage();
            WebView webView = new WebView();
            WebEngine engine = webView.getEngine();
            stage.setScene(new Scene(webView, 620, 360));
            stage.setOpacity(0.02);
            stage.setAlwaysOnTop(true);
            stage.show();

            engine.getLoadWorker().stateProperty().addListener((observable, oldState, newState) -> {
                if (newState != javafx.concurrent.Worker.State.SUCCEEDED) {
                    return;
                }
                JSObject window = (JSObject) engine.executeScript("window");
                window.setMember("javaBridge", new TestEditorBridge(webView, engine));
                Timeline timeline = new Timeline();
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(150), event -> {
                    stage.toFront();
                    stage.requestFocus();
                    webView.requestFocus();
                }));
                for (int index = 0; index < actions.size(); index++) {
                    EditorAction action = actions.get(index);
                    timeline.getKeyFrames().add(new KeyFrame(
                            Duration.millis(400 + index * 250L),
                            event -> action.accept(webView, engine)));
                }
                timeline.getKeyFrames().add(new KeyFrame(
                        Duration.millis(800 + actions.size() * 250L),
                        event -> {
                            try {
                                result.complete(readState(engine));
                            } catch (Throwable error) {
                                result.completeExceptionally(error);
                            } finally {
                                stage.close();
                            }
                        }));
                timeline.play();
            });

            engine.loadContent(new SimpleMarkdownRenderer().render(new OpenDocument(
                    Path.of("D:/Jnote/notes/real-input-test.md"), NoteFormat.MARKDOWN, markdown)));
        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private static EditorState readState(WebEngine engine) {
        String html = String.valueOf(engine.executeScript(
                "document.querySelector('.markdown-editor').innerHTML"));
        String markdown = String.valueOf(engine.executeScript(
                "window.jnoteSerialize ? window.jnoteSerialize() : ''"));
        int listCount = ((Number) engine.executeScript(
                "document.querySelectorAll('.todo-item').length")).intValue();
        boolean allItemsHaveBullets = (Boolean) engine.executeScript("""
                (function () {
                  const items = Array.from(document.querySelectorAll('.todo-item'));
                  return items.length > 0 && items.every(function (item) {
                    const style = window.getComputedStyle(item, '::before');
                    return style.width === '7px' && style.backgroundColor !== 'rgba(0, 0, 0, 0)';
                  });
                })()
                """);
        boolean usesIsolatedEditingHosts = (Boolean) engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  const units = Array.from(editor.querySelectorAll(
                    '.body-copy, .heading-one, .heading-two, .todo-item, .code-content'));
                  return editor.getAttribute('contenteditable') === 'false'
                    && units.length > 0
                    && units.every(function (unit) {
                      return unit.getAttribute('contenteditable') === 'true';
                    });
                })()
                """);
        boolean hasOnlyManagedTopLevelBlocks = (Boolean) engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  return Array.from(editor.childNodes).every(function (node) {
                    return node.nodeType === Node.ELEMENT_NODE
                      && node.classList.contains('md-block');
                  });
                })()
                """);
        boolean selectionSpansBlocks = (Boolean) engine.executeScript("""
                (function () {
                  const selection = window.getSelection();
                  if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return false;
                  const range = selection.getRangeAt(0);
                  function blockOf(node) {
                    const element = node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement;
                    return element && element.closest ? element.closest('.md-block') : null;
                  }
                  const startBlock = blockOf(range.startContainer);
                  const endBlock = blockOf(range.endContainer);
                  return !!startBlock && !!endBlock && startBlock !== endBlock;
                })()
                """);
        return new EditorState(html, markdown, listCount, allItemsHaveBullets,
                usesIsolatedEditingHosts, hasOnlyManagedTopLevelBlocks, selectionSpansBlocks);
    }

    private record EditorState(
            String html,
            String markdown,
            int listCount,
            boolean allItemsHaveBullets,
            boolean usesIsolatedEditingHosts,
            boolean hasOnlyManagedTopLevelBlocks,
            boolean selectionSpansBlocks) {
    }

    public static final class TestEditorBridge {
        private final WebView webView;
        private final WebEngine engine;

        public TestEditorBridge(WebView webView, WebEngine engine) {
            this.webView = webView;
            this.engine = engine;
        }

        public void markDirty() {
            // The integration test reads the editor DOM directly.
        }

        public void refocusEditor() {
            Platform.runLater(() -> {
                webView.requestFocus();
                engine.executeScript(
                        "window.jnoteRestoreEditorFocus && window.jnoteRestoreEditorFocus()");
            });
        }
    }
}
