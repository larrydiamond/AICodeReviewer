package com.ldiamond.dli;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Queue;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.tools.PDFText2HTML;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.openai.OpenAiChatModel;
import lombok.extern.java.Log;

@Log
@Component
@Profile("!test")
public class App implements ApplicationRunner {
    // Text only models
    static final String gemma2 = "gemma2";
    static final String llama3 = "llama3.1";
    static final String llama32 = "llama3.2";

    // Coding models
    static final String QWEN25CODER = "qwen2.5-coder";
    static final String FALCON3 = "falcon3";
    static final String DEEPSEEKR1 = "deepseek-r1";
    
    @Override
    public void run(ApplicationArguments args) throws Exception {
        log.info("ApplicationRunner: " + args.getOptionNames());

        // Ollama's OpenAI-compatible endpoint; the model name is chosen per request.
        final ChatModel openAI = OpenAiChatModel.builder()
            .apiKey("ollama")
            .baseUrl("http://localhost:11434/v1")
            .modelName(gemma2)
            .build();


        List<String> textModels = new ArrayList<>();
        textModels.add(gemma2);
        textModels.add(llama3);
        textModels.add(llama32);
        
        final String classifierRequest = "Is a tree most like a plant, an animal, or a car? Please tell me just the one word answer with no punctuation";
        Map<String,Integer> classifierResults = new HashMap<>();
        for (String model : textModels) {
            String answer = userMessageOnly(openAI, model, classifierRequest).trim();
//            log.info ("Classifier " + model + " = " + answer);
            Integer count = classifierResults.get(answer);
            if (count == null) {
                classifierResults.put(answer, 1);
            } else {
                classifierResults.put(answer, count + 1);
            }
        }

        int mostCommonCount = 0;
        String mostCommonAnswer = "";
        for (Entry<String,Integer> entry : classifierResults.entrySet()) {
            if (entry.getValue() > mostCommonCount) {
                mostCommonCount = entry.getValue();
                mostCommonAnswer = entry.getKey();
            }
        }
        // So did one model hallucinate?  If they did then that hallucination is probably not the most common answer.  
        // performance enhancement for the future - call the different models at the same time in different threads
        // https://en.wikipedia.org/wiki/Hamming_code used for LLMs
        log.info ("Most common answer to " + classifierRequest + " was " + mostCommonAnswer + " with count = " + mostCommonCount);

        List<String> codingModels = new ArrayList<>();
        codingModels.add(QWEN25CODER);
        codingModels.add(FALCON3);
        codingModels.add(gemma2);
//        codingModels.add(DEEPSEEKR1);

        Path filePath = Paths.get(args.getNonOptionArgs().get(0));
        if (Files.isRegularFile(filePath)) {
            List<String> thisFile = Files.readAllLines(filePath);
            String contents = String.join("\n", thisFile);

            String codeReviewSystemMessage = "You are a helpful code reviewer looking for bugs, security problems, and performance problems in source code";
            String codeReviewUserMessagePrefix = "Please rewrite this class to fix bugs, security problems, and performance problems in this code.   If there are no problems then just reply with 'no problem'. ";

            Map<String,String> responses = new HashMap<>();
            for (String model : codingModels) {
                String response = systemUserMessage(openAI, model, codeReviewSystemMessage, codeReviewUserMessagePrefix + contents);
                if ((response != null) && (response.length() > 20) && (!response.startsWith("No problem"))) {
                    responses.put(model, response);
//                    log.info(model + " " + response);
                }
            }

            if (responses.size() > 1) {
                // LLM as a judge https://huggingface.co/learn/cookbook/en/llm_judge
                StringBuilder sb = new StringBuilder();
                sb.append("Different coders rewrote the class below to remove bugs, security problems, and performance problems.  Please return only the choice name of the choice that performed best: ");
                for (Map.Entry<String,String> entry : responses.entrySet()) {
                    sb.append(" Choice name is " + entry.getKey() + " text is ''' " + entry.getValue() + " ''' , ");
                }

                String aggResponse = systemUserMessage(openAI, gemma2, codeReviewSystemMessage, sb.toString()).trim();
                log.info(filePath.toString() + " AggResponse = " + aggResponse);

                String bestResponse = responses.get(aggResponse);
                if (bestResponse != null) {
                    log.info(filePath.toString() + " Best response was " + bestResponse);
                } else {
                    int earliest = Integer.MAX_VALUE;
                    String earliestName = responses.keySet().iterator().next();
                    for (Map.Entry<String,String> entry : responses.entrySet()) {
                        int responseOffset = aggResponse.indexOf(entry.getKey());
                        if (responseOffset != -1) {
                            if (responseOffset < earliest) {
                                earliest = responseOffset;
                                earliestName = entry.getKey();
                            }
                        }
                    }
                    log.info(filePath.toString() + " Best response was " + responses.get(earliestName));
                }
            } else {
                if (responses.size() == 1) {
                    log.info(filePath.toString() + " Only response was " + responses.values().iterator().next());
                } else {
                    log.info (filePath.toString() + " no coding recommendations");
                }
            }

        } else {
            log.info("Not a file");
        }
        
    }

    public String userMessageOnly(final ChatModel openAI, final String model, final String userMessage) {
        return chat(openAI, model, UserMessage.from(userMessage));
    }

    public String systemUserMessage (final ChatModel openAI, final String model, final String systemMessage, final String userMessage) {
        return chat(openAI, model, SystemMessage.from(systemMessage), UserMessage.from(userMessage));
    }

    public String userImage (final ChatModel openAI, final String model, final String userMessage, final String imageFileName) {
        try {
            return chat(openAI, model,
                UserMessage.from(TextContent.from(userMessage), imageContent(imageFileName)));
        } catch (Exception e) {
            e.printStackTrace();
            log.severe("Could not userImage for model " + model);
            return "";
        }
    }

    public String userTextAttachment (final ChatModel openAI, final String model, final String systemMessage, final String userMessage, final String textAttachment) {
        try {
            return chat(openAI, model,
                SystemMessage.from(systemMessage),
                UserMessage.from(TextContent.from(userMessage), TextContent.from(textAttachment)));
        } catch (Exception e) {
            e.printStackTrace();
            log.severe("Could not userTextAttachment for model " + model);
            return "";
        }
    }

    public String userSystemImage (final ChatModel openAI, final String model, final String userMessage, final String systemMessage, final String imageFileName) {
        try {
            return chat(openAI, model,
                SystemMessage.from(systemMessage),
                UserMessage.from(TextContent.from(userMessage), imageContent(imageFileName)));
        } catch (Exception e) {
            e.printStackTrace();
            log.severe("Could not userSystemImage for model " + model);
            return "";
        }
    }

    private String chat(final ChatModel openAI, final String model, final ChatMessage... messages) {
        final ChatRequest chatRequest = ChatRequest.builder()
            .modelName(model)
            .messages(messages)
            .temperature(0.0)
            .build();
        return openAI.chat(chatRequest).aiMessage().text();
    }

    static ImageContent imageContent(final String imageFileName) throws IOException {
        final Path path = Paths.get(imageFileName);
        final String base64 = Base64.getEncoder().encodeToString(Files.readAllBytes(path));
        return ImageContent.from(base64, imageMimeType(path));
    }

    static String imageMimeType(final Path path) {
        final String name = path.getFileName().toString().toLowerCase();
        final String extension = name.substring(name.lastIndexOf('.') + 1);
        return switch (extension) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/png";
        };
    }

    public String getTextFromPDF (final String filename) {
        PDFTextStripper pdfTextStripper = new PDFTextStripper();
        try (PDDocument document = Loader.loadPDF(new RandomAccessReadBufferedFile(filename))) {
            return pdfTextStripper.getText(document);
        } catch (IOException e) {
            e.printStackTrace();
            return "";
        }
    }

    public String getHtmlFromPDF (final String filename) {
        try (PDDocument document = Loader.loadPDF(new RandomAccessReadBufferedFile(filename))) {
            PDFText2HTML pdfTextStripper = new PDFText2HTML();
            return pdfTextStripper.getText(document);
        } catch (IOException e) {
            e.printStackTrace();
            return "";
        }
    }

    public String readDirectoryTreeToString(final String directoryPath, final String extension) throws IOException {
        final List<String> fileContents = new ArrayList<>();
        final Path directory = Paths.get(directoryPath);
//        log.info ("Directory = " + directory.toString());

        Queue<Path> dirs = new LinkedList<>();
        dirs.add(directory);

        while (!dirs.isEmpty()) {
            Path dir = dirs.poll();
            if (dir != null) {
                DirectoryStream<Path> dsp = Files.newDirectoryStream(dir);
                for (Path p : dsp) {
                    if (Files.isDirectory(p)) {
                        dirs.add(p);
                    } else {
                        if (p.toString().endsWith(".java")) {
                            List<String> thisFile = Files.readAllLines(p);
//                            log.info("file contents for " + p.toString() + " = " + thisFile.toString());
                            fileContents.addAll(thisFile);
                        }                        
                    }
                }
                dsp.close();
            }
        }

        return String.join("", fileContents);
    }
    
}
    
