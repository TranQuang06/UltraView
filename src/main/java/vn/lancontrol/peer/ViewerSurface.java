package vn.lancontrol.peer;

import java.util.EnumSet;
import java.util.function.Consumer;

import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.protocol.FrameCodec.Type;

final class ViewerSurface extends StackPane {
    private static final long MOVE_INTERVAL = 33_333_334L;
    private static final Frame RELEASE_ALL = new Frame(Type.RELEASE_ALL, new byte[0]);
    private final ImageView image = new ImageView();
    private final Label waiting = new Label("Đang chờ ảnh đầu tiên…");
    private final EnumSet<KeyCode> keys = EnumSet.noneOf(KeyCode.class);
    private final EnumSet<MouseButton> buttons = EnumSet.noneOf(MouseButton.class);
    private final Consumer<Frame> output;
    private final Consumer<String> telemetry;
    private final FrameStats stats = new FrameStats();
    private ViewerInput.Position lastPosition;
    private long lastMove = System.nanoTime() - MOVE_INTERVAL;
    private boolean ready;

    ViewerSurface(Consumer<Frame> output, Consumer<String> telemetry) {
        this.output = output;
        this.telemetry = telemetry;
        getStyleClass().add("viewport");
        setMinSize(1, 1);
        setFocusTraversable(true);
        waiting.setMouseTransparent(true);
        image.setMouseTransparent(true);
        image.setPreserveRatio(true);
        image.fitWidthProperty().bind(widthProperty());
        image.fitHeightProperty().bind(heightProperty());
        getChildren().addAll(image, waiting);
        focusedProperty().addListener((property, previous, focused) -> {
            if (!focused) {
                release();
            }
        });
        setOnMousePressed(this::mousePress);
        setOnMouseReleased(this::mouseRelease);
        setOnMouseMoved(this::mouseMove);
        setOnMouseDragged(this::mouseMove);
        setOnScroll(event -> {
            var point = position(event.getSceneX(), event.getSceneY());
            if (ready && isFocused() && point != null && event.getDeltaY() != 0) {
                int steps = (int) Math.max(1, Math.min(3, Math.round(Math.abs(event.getDeltaY()) / 40)));
                output.accept(ViewerInput.wheel(point, event.getDeltaY() > 0 ? -steps : steps));
                event.consume();
            }
        });
        setOnKeyPressed(event -> key(event, true));
        setOnKeyReleased(event -> key(event, false));
    }

    void present(Image next, Frame acknowledgment, int jpegBytes) {
        image.setImage(next);
        waiting.setVisible(false);
        String sample = stats.presented(System.nanoTime(), jpegBytes);
        if (sample != null) {
            telemetry.accept(sample);
        }
        output.accept(acknowledgment);
        ready = true;
    }

    void release() {
        if (!keys.isEmpty() || !buttons.isEmpty()) {
            keys.clear();
            buttons.clear();
            output.accept(RELEASE_ALL);
        }
    }

    private void mousePress(MouseEvent event) {
        var at = position(event.getSceneX(), event.getSceneY());
        int button = button(event.getButton());
        if (ready && at != null && button != 0) {
            requestFocus();
            if (buttons.add(event.getButton())) {
                lastPosition = at;
                output.accept(ViewerInput.button(at, button, true));
            }
            event.consume();
        }
    }

    private void mouseRelease(MouseEvent event) {
        if (buttons.remove(event.getButton())) {
            var at = position(event.getSceneX(), event.getSceneY());
            output.accept(ViewerInput.button(at == null ? lastPosition : at, button(event.getButton()), false));
            event.consume();
        }
    }

    private void mouseMove(MouseEvent event) {
        if (ready && isFocused()) {
            var at = position(event.getSceneX(), event.getSceneY());
            if (at != null) {
                lastPosition = at;
                long now = System.nanoTime();
                if (now - lastMove >= MOVE_INTERVAL) {
                    lastMove = now;
                    output.accept(ViewerInput.move(at));
                }
            }
        }
    }

    private void key(KeyEvent event, boolean down) {
        if (!ready || !isFocused()) {
            return;
        }
        int key = ViewerInput.key(event.getCode());
        if (key < 0 || (down && (event.isAltDown() || event.isControlDown() || event.isMetaDown()))) {
            return;
        }
        if (down ? keys.add(event.getCode()) : keys.remove(event.getCode())) {
            output.accept(new Frame(Type.KEY, new byte[]{(byte) key, (byte) (down ? 1 : 0)}));
        }
        event.consume();
    }

    private ViewerInput.Position position(double sceneX, double sceneY) {
        var point = sceneToLocal(sceneX, sceneY);
        return ViewerInput.position(image.getBoundsInParent(), point.getX(), point.getY());
    }

    private static int button(MouseButton button) {
        return switch (button) {
            case PRIMARY -> 1;
            case SECONDARY -> 2;
            default -> 0;
        };
    }
}
