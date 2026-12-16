package vn.lancontrol.peer;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLHandshakeException;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import vn.lancontrol.desktop.DesktopShare;
import vn.lancontrol.desktop.ScreenJpeg;
import vn.lancontrol.protocol.FrameCodec.Frame;
import vn.lancontrol.rendezvous.RendezvousClient;

public final class PeerApp extends Application {
    private static final String TRUST_PASSWORD = "RENDEZVOUS_TRUSTSTORE_PASSWORD";
    private static final String KEY_PASSWORD = "PEER_KEYSTORE_PASSWORD";
    private Stage stage;
    private Scene scene;
    private PeerConfig config;
    private Run current;

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage window) {
        start(window, getParameters().getNamed());
    }

    void start(Stage window, java.util.Map<String, String> arguments) {
        stage = window;
        stage.setTitle("Chia sẻ màn hình LAN");
        scene = new Scene(new VBox(), 840, 380);
        scene.getStylesheets().add(PeerApp.class.getResource("peer.css").toExternalForm());
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> {
            if (current != null) {
                current.close();
            }
        });
        stage.focusedProperty().addListener((property, previous, focused) -> {
            if (!focused && current != null && current.viewer != null) {
                current.viewer.release();
            }
        });
        try {
            config = PeerConfig.parse(arguments);
            home("Sẵn sàng ghép nối trong LAN.");
        } catch (IllegalArgumentException invalid) {
            home(invalid.getMessage());
        }
        stage.show();
    }

    @Override
    public void stop() {
        if (current != null) {
            current.close();
        }
    }

    private void home(String status) {
        var code = new TextField();
        code.setAccessibleText("Mã ghép nối 8 chữ số");
        code.setPromptText("Mã ghép nối 8 chữ số");
        code.setTextFormatter(new TextFormatter<>(change -> change.getControlNewText().matches("[0-9]{0,8}") ? change : null));
        var share = button("Chia sẻ màn hình", "primary", () -> launchRun("Đang đăng ký…", this::share));
        var view = button("Kết nối", "primary", () -> {
            String entered = code.getText();
            launchRun("Đang tra cứu mã…", run -> view(run, entered));
        });
        share.setDisable(config == null);
        view.disableProperty().bind(code.textProperty().length().isNotEqualTo(8));
        code.setDisable(config == null);
        code.setOnAction(event -> view.fire());
        var local = column(title("Chia sẻ máy này"), note("Tạo mã gửi cho người hỗ trợ. Bạn quyết định có cho phép họ điều khiển hay không."), share);
        var remote = column(title("Điều khiển máy khác"), note("Nhập mã mà người ở máy chia sẻ cung cấp."), code, view);
        local.setPrefWidth(360);
        remote.setPrefWidth(360);
        HBox.setHgrow(local, Priority.ALWAYS);
        HBox.setHgrow(remote, Priority.ALWAYS);
        var actions = new HBox(24, local, new Separator(Orientation.VERTICAL), remote);
        actions.getStyleClass().add("actions");
        var body = column(heading("Chia sẻ màn hình LAN"), note(status), actions);
        body.setPadding(new Insets(26));
        show(body, 840, 380, false);
    }

    private void launchRun(String status, Work work) {
        var run = new Run();
        current = run;
        waiting(run, status);
        run.worker = Thread.ofVirtual().unstarted(() -> {
            String result = "Phiên đã kết thúc.";
            try {
                work.run(run);
            } catch (IOException | GeneralSecurityException error) {
                result = describe(error);
            } catch (InterruptedException canceled) {
                Thread.currentThread().interrupt();
                result = "Đã hủy phiên.";
            } finally {
                run.close();
            }
            String message = result;
            Platform.runLater(() -> finish(run, message));
        });
        run.worker.start();
    }

    private void share(Run run) throws IOException, GeneralSecurityException, InterruptedException {
        char[] secret = password(KEY_PASSWORD);
        PeerIdentity identity;
        try {
            identity = PeerIdentity.load(config.keystore(), secret);
        } finally {
            Arrays.fill(secret, '\0');
        }
        var offer = run.own(ShareOffer.publish(rendezvous(), config.bind(), config.sharePort(), identity));
        post(run, () -> {
            var code = new Label(offer.code());
            code.getStyleClass().add("code");
            show(panel("Gửi mã cho người hỗ trợ", code, note("Mã hết hạn sau 2 phút."), cancel(run)), 455, 275, false);
        });
        try (var session = offer.await(ip -> {
            var decision = new CompletableFuture<Boolean>();
            post(run, () -> {
                if (!decision.isDone()) {
                    var yes = button("Chấp nhận", "primary", () -> {
                        if (decision.complete(true)) {
                            waiting(run, "Đang chuẩn bị màn hình…");
                        }
                    });
                    var no = button("Từ chối", "", () -> decision.complete(false));
                    show(panel("Cho phép điều khiển?", note("Máy " + ip.getHostAddress() + " muốn xem màn hình và dùng chuột, bàn phím."),
                            new HBox(10, yes, no)), 455, 230, true);
                }
            });
            return decision;
        }, () -> run.desktop = run.own(new DesktopShare()))) {
            post(run, () -> show(panel("Đang chia sẻ", note("Máy bên kia đang xem và có thể điều khiển."),
                    button("Dừng chia sẻ", "stop", () -> finish(run, "Đã dừng chia sẻ."))), 420, 215, true));
            PeerStreams.share(session, run.desktop, config.targetFps());
        }
    }

    private void view(Run run, String code) throws IOException, GeneralSecurityException, InterruptedException {
        var target = rendezvous().lookup(code);
        post(run, () -> waiting(run, "Đang kết nối và chờ máy chia sẻ chấp thuận…"));
        var session = run.own(DirectSession.connect(target));
        var queue = new ViewerInput();
        run.own(queue::close);
        post(run, () -> {
            var metrics = note("Đang đo FPS…");
            metrics.getStyleClass().add("stream-metrics");
            var surface = new ViewerSurface(frame -> {
                if (!queue.offer(frame)) {
                    finish(run, "Đã ngắt vì hàng đợi thao tác đầy.");
                }
            }, metrics::setText);
            run.viewer = surface;
            var disconnect = button("Ngắt kết nối", "stop", () -> finish(run, "Đã ngắt kết nối."));
            var spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            var bar = new HBox(12, note("Bấm vào ảnh để điều khiển"), spacer, metrics, disconnect);
            bar.setAlignment(Pos.CENTER_LEFT);
            bar.getStyleClass().add("bar");
            var content = new BorderPane(surface);
            content.setTop(bar);
            show(content, 950, 650, false);
        });
        var failure = new AtomicReference<IOException>();
        Thread writer = Thread.ofVirtual().start(() -> {
            try {
                Frame frame;
                while ((frame = queue.take()) != null) {
                    session.send(frame);
                }
            } catch (IOException disconnected) {
                failure.set(disconnected);
                session.close();
            } catch (InterruptedException canceled) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            Frame frame;
            while ((frame = session.receive()) != null) {
                var image = SwingFXUtils.toFXImage(ScreenJpeg.decode(frame), null);
                var acknowledgment = ScreenJpeg.acknowledgment(frame);
                int jpegBytes = ScreenJpeg.jpegBytes(frame);
                post(run, () -> run.viewer.present(image, acknowledgment, jpegBytes));
            }
        } catch (IOException disconnected) {
            if (failure.get() == null) {
                throw disconnected;
            }
        } finally {
            queue.close();
            session.close();
            writer.join();
        }
        if (failure.get() != null) {
            throw failure.get();
        }
    }

    private RendezvousClient rendezvous() throws IOException, GeneralSecurityException {
        char[] secret = password(TRUST_PASSWORD);
        try {
            return new RendezvousClient(config.server(), config.serverPort(), config.truststore(), secret);
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    private static char[] password(String name) throws IOException {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) {
            throw new IOException("Cần đặt biến môi trường " + name + ".");
        }
        return value.toCharArray();
    }

    private void waiting(Run run, String status) {
        show(panel("Chờ kết nối", note(status), cancel(run)), 455, 215, false);
    }

    private Button cancel(Run run) {
        return button("Hủy", "", () -> finish(run, "Đã hủy phiên."));
    }

    private void post(Run run, Runnable update) {
        Platform.runLater(() -> {
            if (current == run && !run.closed) {
                update.run();
            }
        });
    }

    private void finish(Run run, String status) {
        if (current == run) {
            current = null;
            run.close();
            home(status);
        }
    }

    private void show(Parent root, double width, double height, boolean onTop) {
        scene.setRoot(root);
        stage.setAlwaysOnTop(onTop);
        stage.setMinWidth(Math.min(420, width));
        stage.setMinHeight(210);
        stage.setWidth(width);
        stage.setHeight(height);
    }

    private static VBox panel(String title, javafx.scene.Node... items) {
        var box = column(heading(title));
        box.getChildren().addAll(items);
        box.setPadding(new Insets(22));
        return box;
    }

    private static VBox column(javafx.scene.Node... items) {
        var box = new VBox(13, items);
        box.setAlignment(Pos.TOP_LEFT);
        return box;
    }

    private static Label heading(String text) {
        var label = new Label(text);
        label.getStyleClass().add("heading");
        return label;
    }

    private static Label title(String text) {
        var label = new Label(text);
        label.getStyleClass().add("section-title");
        return label;
    }

    private static Label note(String text) {
        var label = new Label(text);
        label.getStyleClass().add("hint");
        label.setWrapText(true);
        return label;
    }

    private static Button button(String text, String style, Runnable action) {
        var button = new Button(text);
        if (!style.isEmpty()) {
            button.getStyleClass().add(style);
        }
        button.setOnAction(event -> action.run());
        return button;
    }

    private static String describe(Exception error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLHandshakeException) {
                return "Không xác thực được chứng chỉ. Kiểm tra truststore và máy đang kết nối.";
            }
        }
        if (error instanceof RendezvousClient.RequestFailed request) {
            return switch (request.status()) {
                case NOT_FOUND -> "Mã sai hoặc đã hết hạn. Hãy lấy mã mới.";
                case RATE_LIMIT -> "Bạn đã gửi quá nhiều yêu cầu. Hãy chờ rồi thử lại.";
                default -> "Máy chủ không ghép nối được: " + request.status();
            };
        }
        if (error instanceof DirectSession.JoinRejected rejected) {
            return switch (rejected.reason()) {
                case DECLINED -> "Máy chia sẻ đã từ chối yêu cầu.";
                case CONSENT_TIMEOUT -> "Đã hết thời gian chờ chấp thuận.";
                case CAPTURE_UNAVAILABLE -> "Máy chia sẻ không chụp được màn hình.";
            };
        }
        if (error instanceof SocketTimeoutException) {
            return "Kết nối hết thời gian chờ. Kiểm tra mạng LAN và mở phiên mới.";
        }
        if (error instanceof java.net.SocketException || error instanceof java.rmi.RemoteException) {
            return "Không kết nối được hoặc phiên đã ngắt. Kiểm tra cổng và mạng LAN.";
        }
        return error.getMessage() == null ? "Không mở được phiên." : error.getMessage();
    }

    @FunctionalInterface
    private interface Work {
        void run(Run run) throws IOException, GeneralSecurityException, InterruptedException;
    }

    private static final class Run implements AutoCloseable {
        private final ArrayDeque<AutoCloseable> resources = new ArrayDeque<>();
        private volatile boolean closed;
        private Thread worker;
        private ViewerSurface viewer;
        private DesktopShare desktop;

        <T extends AutoCloseable> T own(T resource) throws IOException {
            synchronized (this) {
                if (!closed) {
                    resources.addFirst(resource);
                    return resource;
                }
            }
            dispose(resource);
            throw new IOException("Phiên đã hủy.");
        }

        @Override
        public void close() {
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
            }
            AutoCloseable resource;
            while ((resource = resources.pollFirst()) != null) {
                dispose(resource);
            }
            if (worker != Thread.currentThread()) {
                worker.interrupt();
            }
        }

        private static void dispose(AutoCloseable resource) {
            try {
                resource.close();
            } catch (Exception ignored) {
                // Continue closing the other resources even if one was already unusable.
            }
        }
    }
}
