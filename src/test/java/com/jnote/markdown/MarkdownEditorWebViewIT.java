package com.jnote.markdown;

import com.jnote.model.NoteFormat;
import com.jnote.model.OpenDocument;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.util.Duration;
import netscape.javascript.JSObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs keystrokes against the JavaFX WebView used by the application.
 *
 * <p>The IT suffix intentionally keeps these UI tests out of the default
 * Surefire run. Execute explicitly with
 * {@code mvn -Dtest=MarkdownEditorWebViewIT test} on a desktop session.</p>
 */
public class MarkdownEditorWebViewIT {
    private static final CountDownLatch FX_STARTED = new CountDownLatch(1);

    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            FX_STARTED.countDown();
        });
        assertTrue(FX_STARTED.await(5, TimeUnit.SECONDS), "JavaFX did not start");
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void turnsMarkerThenTypedTextIntoAList() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("-"),
                dispatchKey(" "),
                insertNativeText("item")));

        assertListState(state, "item");
    }

    @Test
    void keepsTextWhenMarkerAndContentArriveInOneEventTurn() throws Exception {
        EditorState state = runScenario(List.of(insertListBurst("item")));

        assertListState(state, "item");
    }

    @Test
    void turnsMarkerThenPastedTextIntoAListWithoutInlineStyles() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("-"),
                dispatchKey(" "),
                pasteRichText("pasted")));

        assertListState(state, "pasted");
        assertEquals(0, state.styledDescendants());
    }

    @Test
    void keepsRichlyPastedListTextStyleFreeAfterEnter() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("-"),
                dispatchKey(" "),
                pasteRichText("pasted"),
                dispatchKey("Enter")));

        assertEquals(2, state.listCount(), state.toString());
        assertEquals("pasted", state.itemText(), state.toString());
        assertEquals("# Section\n- pasted\n- ", state.markdown(), state.toString());
        assertEquals(0, state.styledDescendants(), state.toString());
        assertFalse(state.blockBackground().contains("255, 255, 255"), state.toString());
    }

    @Test
    void keepsTextAndSectionBackgroundAfterTypingOnTheSecondListLine() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("- item"),
                dispatchKey("Enter"),
                insertNativeText("next")));

        assertEquals(2, state.listCount(), state.toString());
        assertEquals("# Section\n- item\n- next", state.markdown(), state.toString());
        assertTrue(state.sectionBackgroundsConsistent(), state.toString());
        assertTrue(state.maximumSectionGap() < 0.5, state.toString());
    }

    @Test
    void keepsSecondLineWhenEnterAndContentAreTypedWithoutPauses() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("- item"),
                enterThenInsertTextInOneEventTurn("next")));

        assertEquals(2, state.listCount(), state.toString());
        assertEquals("# Section\n- item\n- next", state.markdown(), state.toString());
    }

    @Test
    void doesNotSuppressImmediateTextInputAfterEnter() throws Exception {
        boolean[] textInputPrevented = {true};
        EditorState state = runScenario(List.of(
                insertNativeText("- item"),
                (robot, engine) -> textInputPrevented[0] = (Boolean) engine.executeScript("""
                        (function () {
                          const editor = document.querySelector('.markdown-editor');
                          editor.dispatchEvent(new KeyboardEvent('keydown', {
                            key: 'Enter',
                            bubbles: true,
                            cancelable: true
                          }));
                          const textInput = new InputEvent('beforeinput', {
                            inputType: 'insertText',
                            data: 'x',
                            bubbles: true,
                            cancelable: true
                          });
                          editor.dispatchEvent(textInput);
                          return textInput.defaultPrevented;
                        })()
                        """)));

        assertFalse(textInputPrevented[0], state.toString());
        assertEquals(2, state.listCount(), state.toString());
        assertEquals("# Section\n- item\n- ", state.markdown(), state.toString());
    }

    @Test
    void doesNotSuppressImmediateTextInputAfterListShortcutSpace() throws Exception {
        boolean[] textInputPrevented = {true};
        EditorState state = runScenario(List.of(
                insertNativeText("-"),
                (robot, engine) -> textInputPrevented[0] = (Boolean) engine.executeScript("""
                        (function () {
                          const editor = document.querySelector('.markdown-editor');
                          editor.dispatchEvent(new KeyboardEvent('keydown', {
                            key: ' ',
                            code: 'Space',
                            bubbles: true,
                            cancelable: true
                          }));
                          const textInput = new InputEvent('beforeinput', {
                            inputType: 'insertText',
                            data: 'x',
                            bubbles: true,
                            cancelable: true
                          });
                          editor.dispatchEvent(textInput);
                          return textInput.defaultPrevented;
                        })()
                        """)));

        assertFalse(textInputPrevented[0], state.toString());
        assertEquals(1, state.listCount(), state.toString());
        assertEquals("# Section\n- ", state.markdown(), state.toString());
    }

    @Test
    void preservesEditedListContentAcrossSerializeAndReload() throws Exception {
        EditorState edited = runScenario(List.of(
                insertNativeText("- item"),
                enterThenInsertTextInOneEventTurn("next")));

        String reloaded = serializeAfterReload(edited.markdown());

        assertEquals("# Section\n- item\n- next", edited.markdown(), edited.toString());
        assertEquals(edited.markdown(), reloaded);
    }

    @Test
    void keepsMarkerFirstChineseInputAndTheNextListLineStable() throws Exception {
        EditorState edited = runScenario(List.of(
                insertNativeText("-"),
                dispatchKey(" "),
                insertNativeText("测试"),
                dispatchKey("Enter"),
                insertNativeText("第二行")));

        assertEquals(2, edited.listCount(), edited.toString());
        assertEquals("# Section\n- 测试\n- 第二行", edited.markdown(), edited.toString());
        assertTrue(edited.allItemsHaveBullets(), edited.toString());
        assertTrue(edited.allItemsUseStableParagraphs(), edited.toString());
        assertTrue(edited.usesIsolatedEditingHosts(), edited.toString());
        assertTrue(edited.hasOnlyManagedTopLevelBlocks(), edited.toString());
        assertEquals(edited.markdown(), serializeAfterReload(edited.markdown()));
    }

    @Test
    void keepsPrefixedChineseInputOnItsOwnListLinesAfterRepeatedEnter() throws Exception {
        EditorState edited = runScenario(List.of(
                insertNativeText("测试"),
                moveCaretToStart(),
                insertNativeText("-"),
                insertNativeText(" "),
                dispatchKey("Enter"),
                insertNativeText("测试"),
                dispatchKey("Enter")));

        assertEquals(3, edited.listCount(), edited.toString());
        assertEquals("# Section\n- 测试\n- 测试\n- ", edited.markdown(), edited.toString());
        assertTrue(edited.allItemsHaveBullets(), edited.toString());
        assertTrue(edited.allItemsUseStableParagraphs(), edited.toString());
        assertTrue(edited.usesIsolatedEditingHosts(), edited.toString());
        assertTrue(edited.hasOnlyManagedTopLevelBlocks(), edited.toString());
        assertEquals(edited.markdown(), serializeAfterReload(edited.markdown()));
    }

    @Test
    void keepsAReloadedListEditableWithoutChangingItsNodeModel() throws Exception {
        EditorState edited = runScenario(
                "# Section\n- 已有\n",
                List.of(
                        moveCaretToEndOfLastTodoItem(),
                        dispatchKey("Enter"),
                        insertNativeText("新增")));

        assertEquals("# Section\n- 已有\n- 新增\n", edited.markdown(), edited.toString());
        assertTrue(edited.allItemsHaveBullets(), edited.toString());
        assertTrue(edited.allItemsUseStableParagraphs(), edited.toString());
        assertTrue(edited.usesIsolatedEditingHosts(), edited.toString());
        assertTrue(edited.hasOnlyManagedTopLevelBlocks(), edited.toString());
        assertEquals(edited.markdown(), serializeAfterReload(edited.markdown()));
    }

    @Test
    void preservesUnexpectedTopLevelContentAsADataIntegrityFallback() throws Exception {
        EditorState state = runScenario(List.of((robot, engine) -> engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  const escaped = document.createElement('div');
                  escaped.textContent = '逃逸文字';
                  editor.appendChild(escaped);
                })()
                """)));

        assertEquals("# Section\n\n逃逸文字", state.markdown(), state.toString());
    }

    @Test
    void extendsAKeyboardSelectionIntoTheNextMarkdownBlock() throws Exception {
        EditorState state = runScenario(
                "第一行\n第二行",
                List.of(selectIntoNextLine()));

        assertTrue(state.selectionSpansBlocks(), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
    }

    @Test
    void keepsMultilineSelectionInsideSectionBackground() throws Exception {
        verifyMultilineSelectionInsideSectionBackground(false);
        verifyMultilineSelectionInsideSectionBackground(true);
    }

    private static void verifyMultilineSelectionInsideSectionBackground(boolean releaseMouse) throws Exception {
        String markdown = "# 前期\n功能设计\nUI设计\n技术选型\n初始化工程 依赖下载";
        List<EditorAction> actions = new ArrayList<>();
        actions.add((robot, engine) -> engine.executeScript("""
                (function () {
                  const paragraphs = document.querySelectorAll('.body-copy');
                  paragraphs[0].focus();
                  paragraphs[0].dispatchEvent(new MouseEvent('mousedown', {button: 0, bubbles: true}));
                  const range = document.createRange();
                  range.setStart(paragraphs[0].firstChild, 0);
                  range.setEnd(paragraphs[3].firstChild, paragraphs[3].textContent.length);
                  const selection = window.getSelection();
                  selection.removeAllRanges();
                  selection.addRange(range);
                })()
                """));
        if (releaseMouse) {
            actions.add((robot, engine) -> engine.executeScript(
                    "window.dispatchEvent(new MouseEvent('mouseup', {button: 0, bubbles: true}))"));
        }
        EditorState state = runScenario(markdown, actions, (webView, engine) -> {
            JSObject bounds = (JSObject) engine.executeScript("""
                    (function () {
                      const paragraph = document.querySelectorAll('.body-copy')[1];
                      const rect = paragraph.getBoundingClientRect();
                      const range = document.createRange();
                      range.selectNodeContents(paragraph);
                      const text = range.getBoundingClientRect();
                      return {left: rect.left, right: rect.right, y: text.top + text.height / 2,
                              textLeft: text.left, textRight: text.right};
                    })()
                    """);
            WritableImage image = webView.snapshot(null, null);
            String snapshotPath = System.getProperty("jnote.selectionSnapshot");
            if (snapshotPath != null) {
                try {
                    javax.imageio.ImageIO.write(javafx.embed.swing.SwingFXUtils.fromFXImage(image, null),
                            "png", Path.of(snapshotPath).toFile());
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            }
            int left = ((Number) bounds.getMember("left")).intValue();
            int right = ((Number) bounds.getMember("right")).intValue();
            int y = ((Number) bounds.getMember("y")).intValue();
            // Check painted pixels, not just Range rectangles: WebKit also paints gaps between blocks.
            int selectedPixels = 0;
            for (int x = ((Number) bounds.getMember("textLeft")).intValue();
                 x < ((Number) bounds.getMember("textRight")).intValue(); x++) {
                if (isSelectionBlue(image.getPixelReader().getColor(x, y))) selectedPixels++;
            }
            assertTrue(selectedPixels > 10, "The middle line must visibly remain selected");
            assertFalse(isSelectionBlue(image.getPixelReader().getColor(left - 5, y)),
                    "Selection spills into the left page gutter");
            assertFalse(isSelectionBlue(image.getPixelReader().getColor(right + 5, y)),
                    "Selection spills into the right page gutter");
        });
        assertTrue(state.selectionSpansBlocks(), state.toString());
        assertEquals(releaseMouse, state.usesIsolatedEditingHosts(), state.toString());
        assertEquals(markdown, state.markdown());
    }

    private static boolean isSelectionBlue(Color color) {
        return color.getBlue() > 0.6 && color.getBlue() > color.getRed() + 0.25;
    }

    @Test
    void keepsListShortcutStableAfterMouseCaretPlacement() throws Exception {
        boolean[] selectionModeEnabled = {false};
        EditorState state = runScenario(List.of(
                placeCaretWithMouseSelectionMode(selectionModeEnabled),
                insertNativeText("-"),
                dispatchKey(" "),
                insertNativeText("测试")));

        assertTrue(selectionModeEnabled[0], state.toString());
        assertListState(state, "测试");
    }

    @Test
    void turnsTextPrefixedWithMarkerIntoAList() throws Exception {
        EditorState state = runScenario(List.of(
                insertNativeText("item"),
                moveCaretToStart(),
                insertNativeText("-"),
                insertNativeText(" ")));

        assertListState(state, "item");
    }

    private static EditorAction pasteRichText(String text) {
        return (robot, engine) -> {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("__jnoteTestText", text);
            engine.executeScript("""
                    (function () {
                      const value = String(window.__jnoteTestText || '');
                      const pasteEvent = new Event('paste', { bubbles: true, cancelable: true });
                      Object.defineProperty(pasteEvent, 'clipboardData', {
                        value: {
                          items: [],
                          getData: function (type) {
                            if (type === 'text/plain') return value;
                            if (type === 'text/html') {
                              return '<span style="background-color: white">' + value + '</span>';
                            }
                            return '';
                          }
                        }
                      });
                      document.querySelector('.markdown-editor').dispatchEvent(pasteEvent);
                      delete window.__jnoteTestText;
                    })()
                    """);
        };
    }

    private static EditorAction insertNativeText(String text) {
        return (robot, engine) -> {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("__jnoteTestText", text);
            engine.executeScript("""
                    document.execCommand('insertText', false, window.__jnoteTestText);
                    delete window.__jnoteTestText;
                    """);
        };
    }

    private static EditorAction insertListBurst(String text) {
        return (robot, engine) -> {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("__jnoteTestText", text);
            engine.executeScript("""
                    (function () {
                      const editor = document.querySelector('.markdown-editor');
                      document.execCommand('insertText', false, '-');
                      editor.dispatchEvent(new KeyboardEvent('keydown', {
                        key: ' ',
                        bubbles: true,
                        cancelable: true
                      }));
                      document.execCommand('insertText', false, window.__jnoteTestText);
                      delete window.__jnoteTestText;
                    })()
                    """);
        };
    }

    private static EditorAction enterThenInsertTextInOneEventTurn(String text) {
        return (robot, engine) -> {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("__jnoteTestText", text);
            engine.executeScript("""
                    (function () {
                      const editor = document.querySelector('.markdown-editor');
                      editor.dispatchEvent(new KeyboardEvent('keydown', {
                        key: 'Enter',
                        bubbles: true,
                        cancelable: true
                      }));
                      document.execCommand('insertText', false, window.__jnoteTestText);
                      delete window.__jnoteTestText;
                    })()
                    """);
        };
    }

    private static EditorAction moveCaretToStart() {
        return (robot, engine) -> engine.executeScript("""
                (function () {
                  const unit = document.querySelector('.markdown-editor .body-copy:last-child');
                  const range = document.createRange();
                  range.selectNodeContents(unit);
                  range.collapse(true);
                  const selection = window.getSelection();
                  selection.removeAllRanges();
                  selection.addRange(range);
                })()
                """);
    }

    private static EditorAction moveCaretToEndOfLastTodoItem() {
        return (robot, engine) -> engine.executeScript("""
                (function () {
                  const items = document.querySelectorAll('.markdown-editor .todo-item');
                  const unit = items[items.length - 1];
                  const range = document.createRange();
                  range.selectNodeContents(unit);
                  range.collapse(false);
                  const selection = window.getSelection();
                  selection.removeAllRanges();
                  selection.addRange(range);
                })()
                """);
    }

    private static EditorAction selectIntoNextLine() {
        return (robot, engine) -> engine.executeScript("""
                    (function () {
                      const paragraph = document.querySelector('.markdown-editor .body-copy');
                      paragraph.focus();
                      const range = document.createRange();
                      range.selectNodeContents(paragraph);
                      range.collapse(true);
                      const selection = window.getSelection();
                      selection.removeAllRanges();
                      selection.addRange(range);
                      paragraph.dispatchEvent(new KeyboardEvent('keydown', {
                        key: 'ArrowDown',
                        shiftKey: true,
                        bubbles: true,
                        cancelable: true
                      }));
                      selection.modify('extend', 'forward', 'line');
                      paragraph.dispatchEvent(new KeyboardEvent('keyup', {
                        key: 'ArrowDown',
                        shiftKey: true,
                        bubbles: true,
                        cancelable: true
                      }));
                    })()
                    """);
    }

    private static EditorAction placeCaretWithMouseSelectionMode(boolean[] selectionModeEnabled) {
        return (robot, engine) -> selectionModeEnabled[0] = (Boolean) engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  const paragraphs = document.querySelectorAll('.markdown-editor .body-copy');
                  const paragraph = paragraphs[paragraphs.length - 1];
                  paragraph.dispatchEvent(new MouseEvent('mousedown', {
                    button: 0,
                    bubbles: true,
                    cancelable: true
                  }));
                  const enabled = editor.getAttribute('contenteditable') === 'true';
                  const range = document.createRange();
                  range.selectNodeContents(paragraph);
                  range.collapse(true);
                  const selection = window.getSelection();
                  selection.removeAllRanges();
                  selection.addRange(range);
                  paragraph.dispatchEvent(new MouseEvent('mouseup', {
                    button: 0,
                    bubbles: true,
                    cancelable: true
                  }));
                  return enabled;
                })()
                """);
    }

    private static EditorAction dispatchKey(String key) {
        return (robot, engine) -> {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("__jnoteTestKey", key);
            engine.executeScript("""
                    (function () {
                      const editor = document.querySelector('.markdown-editor');
                      editor.dispatchEvent(new KeyboardEvent('keydown', {
                        key: window.__jnoteTestKey,
                        bubbles: true,
                        cancelable: true
                      }));
                      delete window.__jnoteTestKey;
                    })()
                    """);
        };
    }

    private static void assertListState(EditorState state, String expectedText) {
        assertEquals(1, state.listCount(), state.toString());
        assertEquals(expectedText, state.itemText(), state.toString());
        assertEquals("# Section\n- " + expectedText, state.markdown(), state.toString());
        assertFalse(state.html().contains("body-copy"), state.toString());
        assertEquals("7px", state.bulletWidth(), state.toString());
        assertFalse(state.bulletBackground().equals("rgba(0, 0, 0, 0)"), state.toString());
        assertFalse(state.blockBackground().contains("255, 255, 255"), state.toString());
        assertTrue(state.usesIsolatedEditingHosts(), state.toString());
        assertTrue(state.hasOnlyManagedTopLevelBlocks(), state.toString());
    }

    private static EditorState runScenario(List<EditorAction> actions) throws Exception {
        return runScenario("# Section\n", actions);
    }

    private static EditorState runScenario(String markdown, List<EditorAction> actions) throws Exception {
        return runScenario(markdown, actions, (webView, engine) -> { });
    }

    private static EditorState runScenario(String markdown, List<EditorAction> actions,
                                           BiConsumer<WebView, WebEngine> verifyView) throws Exception {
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
                Robot robot = new Robot();
                List<String> trace = new ArrayList<>();
                Timeline timeline = new Timeline();
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(120), event -> {
                    stage.toFront();
                    stage.requestFocus();
                    webView.requestFocus();
                    engine.executeScript("""
                            (function () {
                              const paragraphs = document.querySelectorAll('.body-copy');
                              const paragraph = paragraphs[paragraphs.length - 1];
                              paragraph.focus();
                              const range = document.createRange();
                              range.selectNodeContents(paragraph);
                              range.collapse(true);
                              const selection = window.getSelection();
                              selection.removeAllRanges();
                              selection.addRange(range);
                            })()
                            """);
                    engine.executeScript("""
                            window.__editorEvents = [];
                            ['keydown', 'beforeinput', 'input', 'keyup'].forEach(function (type) {
                              document.addEventListener(type, function (event) {
                                const selection = window.getSelection();
                                window.__editorEvents.push({
                                  type: type,
                                  key: event.key || '',
                                  data: event.data || '',
                                  inputType: event.inputType || '',
                                  prevented: event.defaultPrevented,
                                  text: document.querySelector('.markdown-editor').textContent,
                                  offset: selection ? selection.anchorOffset : -1
                                });
                              }, false);
                            });
                            """);
                }));
                timeline.getKeyFrames().add(new KeyFrame(Duration.millis(320), event -> {
                    stage.toFront();
                    stage.requestFocus();
                    webView.requestFocus();
                }));
                for (int index = 0; index < actions.size(); index++) {
                    EditorAction action = actions.get(index);
                    int actionIndex = index;
                    timeline.getKeyFrames().add(new KeyFrame(
                            Duration.millis(500 + index * 200L),
                            event -> action.accept(robot, engine)));
                    timeline.getKeyFrames().add(new KeyFrame(
                            Duration.millis(600 + index * 200L),
                            event -> trace.add(actionIndex + ": " + readTrace(engine))));
                }
                timeline.getKeyFrames().add(new KeyFrame(
                        Duration.millis(800 + actions.size() * 200L),
                        event -> {
                            try {
                                verifyView.accept(webView, engine);
                                result.complete(readState(engine, trace));
                            } catch (Throwable error) {
                                result.completeExceptionally(error);
                            } finally {
                                stage.close();
                            }
                        }));
                timeline.play();
            });

            engine.loadContent(renderEditor(markdown));
        });
        return result.get(12, TimeUnit.SECONDS);
    }

    private static String serializeAfterReload(String markdown) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            Stage stage = new Stage();
            WebView webView = new WebView();
            WebEngine engine = webView.getEngine();
            stage.setScene(new Scene(webView, 620, 360));
            stage.setOpacity(0.02);
            stage.show();
            engine.getLoadWorker().stateProperty().addListener((observable, oldState, newState) -> {
                if (newState != javafx.concurrent.Worker.State.SUCCEEDED) {
                    return;
                }
                Timeline timeline = new Timeline(new KeyFrame(Duration.millis(120), event -> {
                    try {
                        result.complete(String.valueOf(engine.executeScript(
                                "window.jnoteSerialize ? window.jnoteSerialize() : ''")));
                    } catch (Throwable error) {
                        result.completeExceptionally(error);
                    } finally {
                        stage.close();
                    }
                }));
                timeline.play();
            });
            engine.loadContent(renderEditor(markdown));
        });
        return result.get(5, TimeUnit.SECONDS);
    }

    private static EditorState readState(WebEngine engine, List<String> trace) {
        String html = String.valueOf(engine.executeScript(
                "document.querySelector('.markdown-editor').innerHTML"));
        String markdown = String.valueOf(engine.executeScript(
                "window.jnoteSerialize ? window.jnoteSerialize() : ''"));
        int listCount = ((Number) engine.executeScript(
                "document.querySelectorAll('.todo-item').length")).intValue();
        String itemText = String.valueOf(engine.executeScript(
                "(document.querySelector('.todo-item') || {}).textContent || ''"));
        int styledDescendants = ((Number) engine.executeScript(
                "document.querySelectorAll('.todo-item [style]').length")).intValue();
        String bulletWidth = String.valueOf(engine.executeScript("""
                (function () {
                  const item = document.querySelector('.todo-item');
                  return item ? window.getComputedStyle(item, '::before').width : '';
                })()
                """));
        String bulletBackground = String.valueOf(engine.executeScript("""
                (function () {
                  const item = document.querySelector('.todo-item');
                  return item ? window.getComputedStyle(item, '::before').backgroundColor : '';
                })()
                """));
        String blockBackground = String.valueOf(engine.executeScript("""
                (function () {
                  const item = document.querySelector('.todo-item');
                  return item ? window.getComputedStyle(item).backgroundColor : '';
                })()
                """));
        boolean sectionBackgroundsConsistent = (Boolean) engine.executeScript("""
                (function () {
                  const blocks = Array.from(document.querySelector('.markdown-editor').children)
                    .filter(function (block) { return block.classList.contains('in-section'); });
                  if (!blocks.length) return true;
                  const expected = window.getComputedStyle(blocks[0]).backgroundColor;
                  return blocks.every(function (block) {
                    return window.getComputedStyle(block).backgroundColor === expected;
                  });
                })()
                """);
        double maximumSectionGap = ((Number) engine.executeScript("""
                (function () {
                  const blocks = Array.from(document.querySelector('.markdown-editor').children)
                    .filter(function (block) { return block.classList.contains('in-section'); });
                  let maximum = 0;
                  for (let index = 1; index < blocks.length; index++) {
                    const previous = blocks[index - 1].getBoundingClientRect();
                    const current = blocks[index].getBoundingClientRect();
                    maximum = Math.max(maximum, Math.abs(current.top - previous.bottom));
                  }
                  return maximum;
                })()
                """)).doubleValue();
        boolean allItemsHaveBullets = (Boolean) engine.executeScript("""
                (function () {
                  const items = Array.from(document.querySelectorAll('.todo-item'));
                  return items.length > 0 && items.every(function (item) {
                    const style = window.getComputedStyle(item, '::before');
                    return style.width === '7px' && style.backgroundColor !== 'rgba(0, 0, 0, 0)';
                  });
                })()
                """);
        boolean allItemsUseStableParagraphs = (Boolean) engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  const items = Array.from(document.querySelectorAll('.todo-item'));
                  return items.length > 0 && items.every(function (item) {
                    return item.tagName === 'P' && item.parentElement === editor;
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
        String events = String.valueOf(engine.executeScript("JSON.stringify(window.__editorEvents || [])"));
        return new EditorState(
                html,
                markdown,
                listCount,
                itemText,
                styledDescendants,
                bulletWidth,
                bulletBackground,
                blockBackground,
                sectionBackgroundsConsistent,
                maximumSectionGap,
                allItemsHaveBullets,
                allItemsUseStableParagraphs,
                usesIsolatedEditingHosts,
                hasOnlyManagedTopLevelBlocks,
                selectionSpansBlocks,
                List.copyOf(trace),
                events);
    }

    private static String readTrace(WebEngine engine) {
        return String.valueOf(engine.executeScript("""
                (function () {
                  const editor = document.querySelector('.markdown-editor');
                  const selection = window.getSelection();
                  const node = selection && selection.anchorNode;
                  const nodeName = node ? (node.nodeName + ':' + (node.textContent || '')) : 'none';
                  return editor.innerHTML
                    + ' | active=' + (document.activeElement && document.activeElement.className)
                    + ' | anchor=' + nodeName
                    + '@' + (selection ? selection.anchorOffset : -1);
                })()
                """));
    }

    @FunctionalInterface
    private interface EditorAction {
        void accept(Robot robot, WebEngine engine);
    }

    private static String renderEditor(String markdown) {
        return new SimpleMarkdownRenderer().render(new OpenDocument(
                Path.of("D:/Jnote/notes/webview-test.md"),
                NoteFormat.MARKDOWN,
                markdown));
    }

    private record EditorState(
            String html,
            String markdown,
            int listCount,
            String itemText,
            int styledDescendants,
            String bulletWidth,
            String bulletBackground,
            String blockBackground,
            boolean sectionBackgroundsConsistent,
            double maximumSectionGap,
            boolean allItemsHaveBullets,
            boolean allItemsUseStableParagraphs,
            boolean usesIsolatedEditingHosts,
            boolean hasOnlyManagedTopLevelBlocks,
            boolean selectionSpansBlocks,
            List<String> trace,
            String events) {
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
