package com.ldiamond.dli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

class AppChatWrappersTest {

    private static final String MODEL = "test-model";
    private static final String REPLY = "model reply";

    private final App app = new App();

    private ChatModel openAI;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        openAI = mock(ChatModel.class);
    }

    private void replyWith(final String content) {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from(content)).build();
        when(openAI.chat(any(ChatRequest.class))).thenReturn(response);
    }

    private void failWith(final RuntimeException e) {
        when(openAI.chat(any(ChatRequest.class))).thenThrow(e);
    }

    private ChatRequest capturedRequest() {
        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(openAI).chat(captor.capture());
        return captor.getValue();
    }

    private Path imageFile() throws IOException {
        return Files.write(tempDir.resolve("pixel.png"), new byte[] { 1, 2, 3, 4 });
    }

    private static List<Content> userContentParts(final ChatMessage message) {
        assertThat(message).isInstanceOf(UserMessage.class);
        return ((UserMessage) message).contents();
    }

    private static String systemText(final ChatMessage message) {
        assertThat(message).isInstanceOf(SystemMessage.class);
        return ((SystemMessage) message).text();
    }

    private static String userText(final ChatMessage message) {
        assertThat(message).isInstanceOf(UserMessage.class);
        return ((UserMessage) message).singleText();
    }

    private static String textOf(final Content part) {
        assertThat(part).isInstanceOf(TextContent.class);
        return ((TextContent) part).text();
    }

    private static String imageDataUrlOf(final Content part) {
        assertThat(part).isInstanceOf(ImageContent.class);
        ImageContent image = (ImageContent) part;
        return "data:" + image.image().mimeType() + ";base64," + image.image().base64Data();
    }

    private static void assertDeterministic(final ChatRequest request) {
        assertThat(request.modelName()).isEqualTo(MODEL);
        assertThat(request.temperature()).isEqualTo(0.0);
    }

    @Nested
    class UserMessageOnly {

        @Test
        void returnsReplyText() {
            replyWith(REPLY);

            assertThat(app.userMessageOnly(openAI, MODEL, "hello")).isEqualTo(REPLY);
        }

        @Test
        void sendsSingleUserMessageWithZeroTemperature() {
            replyWith(REPLY);

            app.userMessageOnly(openAI, MODEL, "hello");

            ChatRequest request = capturedRequest();
            assertDeterministic(request);
            assertThat(request.messages()).hasSize(1);
            assertThat(userText(request.messages().get(0))).isEqualTo("hello");
        }

        @Test
        void propagatesFailure() {
            failWith(new IllegalStateException("boom"));

            assertThatThrownBy(() -> app.userMessageOnly(openAI, MODEL, "hello"))
                .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    class SystemUserMessage {

        @Test
        void returnsReplyText() {
            replyWith(REPLY);

            assertThat(app.systemUserMessage(openAI, MODEL, "sys", "user")).isEqualTo(REPLY);
        }

        @Test
        void sendsSystemMessageBeforeUserMessage() {
            replyWith(REPLY);

            app.systemUserMessage(openAI, MODEL, "sys", "user");

            ChatRequest request = capturedRequest();
            assertDeterministic(request);
            assertThat(request.messages()).hasSize(2);
            assertThat(systemText(request.messages().get(0))).isEqualTo("sys");
            assertThat(userText(request.messages().get(1))).isEqualTo("user");
        }

        @Test
        void propagatesFailure() {
            failWith(new IllegalStateException("boom"));

            assertThatThrownBy(() -> app.systemUserMessage(openAI, MODEL, "sys", "user"))
                .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    class UserTextAttachment {

        @Test
        void returnsReplyText() {
            replyWith(REPLY);

            assertThat(app.userTextAttachment(openAI, MODEL, "sys", "user", "attachment")).isEqualTo(REPLY);
        }

        @Test
        void sendsAttachmentAsSeparateContentPart() {
            replyWith(REPLY);

            app.userTextAttachment(openAI, MODEL, "sys", "user", "attachment");

            ChatRequest request = capturedRequest();
            assertDeterministic(request);
            assertThat(request.messages()).hasSize(2);
            assertThat(systemText(request.messages().get(0))).isEqualTo("sys");
            List<Content> parts = userContentParts(request.messages().get(1));
            assertThat(parts).hasSize(2);
            assertThat(textOf(parts.get(0))).isEqualTo("user");
            assertThat(textOf(parts.get(1))).isEqualTo("attachment");
        }

        @Test
        void returnsEmptyStringOnFailure() {
            failWith(new IllegalStateException("boom"));

            assertThat(app.userTextAttachment(openAI, MODEL, "sys", "user", "attachment")).isEmpty();
        }
    }

    @Nested
    class UserImage {

        @Test
        void returnsReplyText() throws IOException {
            replyWith(REPLY);

            assertThat(app.userImage(openAI, MODEL, "describe", imageFile().toString())).isEqualTo(REPLY);
        }

        @Test
        void sendsTextAndBase64ImageParts() throws IOException {
            replyWith(REPLY);

            app.userImage(openAI, MODEL, "describe", imageFile().toString());

            ChatRequest request = capturedRequest();
            assertDeterministic(request);
            assertThat(request.messages()).hasSize(1);
            List<Content> parts = userContentParts(request.messages().get(0));
            assertThat(parts).hasSize(2);
            assertThat(textOf(parts.get(0))).isEqualTo("describe");
            assertThat(imageDataUrlOf(parts.get(1))).isEqualTo("data:image/png;base64,AQIDBA==");
        }

        @Test
        void returnsEmptyStringWhenImageMissing() {
            assertThat(app.userImage(openAI, MODEL, "describe", tempDir.resolve("missing.png").toString())).isEmpty();
            verify(openAI, never()).chat(any(ChatRequest.class));
        }

        @Test
        void returnsEmptyStringOnFailure() throws IOException {
            failWith(new IllegalStateException("boom"));

            assertThat(app.userImage(openAI, MODEL, "describe", imageFile().toString())).isEmpty();
        }
    }

    @Nested
    class UserSystemImage {

        @Test
        void returnsReplyText() throws IOException {
            replyWith(REPLY);

            assertThat(app.userSystemImage(openAI, MODEL, "describe", "sys", imageFile().toString())).isEqualTo(REPLY);
        }

        @Test
        void sendsSystemMessageThenTextAndImageParts() throws IOException {
            replyWith(REPLY);

            app.userSystemImage(openAI, MODEL, "describe", "sys", imageFile().toString());

            ChatRequest request = capturedRequest();
            assertDeterministic(request);
            assertThat(request.messages()).hasSize(2);
            assertThat(request.messages().get(0)).isInstanceOf(SystemMessage.class);
            assertThat(systemText(request.messages().get(0))).isEqualTo("sys");
            List<Content> parts = userContentParts(request.messages().get(1));
            assertThat(parts).hasSize(2);
            assertThat(textOf(parts.get(0))).isEqualTo("describe");
            assertThat(imageDataUrlOf(parts.get(1))).startsWith("data:image/png;base64,");
        }

        @Test
        void returnsEmptyStringWhenImageMissing() {
            assertThat(app.userSystemImage(openAI, MODEL, "describe", "sys", tempDir.resolve("missing.png").toString()))
                .isEmpty();
            verify(openAI, never()).chat(any(ChatRequest.class));
        }

        @Test
        void returnsEmptyStringOnFailure() throws IOException {
            failWith(new IllegalStateException("boom"));

            assertThat(app.userSystemImage(openAI, MODEL, "describe", "sys", imageFile().toString())).isEmpty();
        }
    }

    @Nested
    class ImageMimeType {

        @Test
        void mapsKnownExtensionsCaseInsensitively() {
            assertThat(App.imageMimeType(Path.of("a.JPG"))).isEqualTo("image/jpeg");
            assertThat(App.imageMimeType(Path.of("a.jpeg"))).isEqualTo("image/jpeg");
            assertThat(App.imageMimeType(Path.of("a.gif"))).isEqualTo("image/gif");
            assertThat(App.imageMimeType(Path.of("a.webp"))).isEqualTo("image/webp");
            assertThat(App.imageMimeType(Path.of("a.png"))).isEqualTo("image/png");
        }

        @Test
        void defaultsToPng() {
            assertThat(App.imageMimeType(Path.of("noextension"))).isEqualTo("image/png");
        }
    }
}
