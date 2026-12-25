package io.cryptoatlas.server;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.NoCredentialsException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;

import java.net.URI;
import java.util.Map;
import java.util.stream.Collectors;

/** The Claude API. The client finds its key in the environment, such as ANTHROPIC_API_KEY. */
final class ClaudeModel implements LanguageModel {

    static final String NEWEST = "claude-opus-5-6";
    private static final long LONGEST = 32_000;
    private static final String KEY = "Set ANTHROPIC_API_KEY to a key from platform.claude.com and start the server again.";

    private final AnthropicClient client;
    private final String name;
    private final String place;

    ClaudeModel(String name, URI url) {
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().fromEnv();
        if (url != null) {
            builder.baseUrl(url.toString());
        }
        this.client = builder.build();
        this.name = name == null || name.isBlank() ? NEWEST : name;
        this.place = url == null ? "Anthropic, over the internet" : url.getHost();
    }

    ClaudeModel(AnthropicClient client, String name) {
        this.client = client;
        this.name = name;
        this.place = "a test";
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String place() {
        return place;
    }

    @Override
    public String ask(String task, String question, Map<String, Object> shape) {
        BetaOutputConfig.Builder output = BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM);
        if (shape != null) {
            BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
            shape.forEach((key, value) -> schema.putAdditionalProperty(key, JsonValue.from(value)));
            output.format(BetaJsonOutputFormat.builder().schema(schema.build()).build());
        }
        // When a safety check of this model stops a harmless question about weak cryptography, another model answers.
        MessageCreateParams request = MessageCreateParams.builder().model(name).maxTokens(LONGEST).system(task).addUserMessage(question)
                .outputConfig(output.build()).fallbacksDefault().addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).build();
        BetaMessage answer;
        BetaMessageAccumulator all = BetaMessageAccumulator.create();
        try (StreamResponse<BetaRawMessageStreamEvent> events = client.beta().messages().createStreaming(request)) {
            events.stream().forEach(all::accumulate);
            answer = all.message();
        } catch (NoCredentialsException e) {
            throw Problem.unanswered("There is no key for the Claude API. " + KEY);
        } catch (UnauthorizedException | PermissionDeniedException e) {
            throw Problem.unanswered("The Claude API did not accept the key. " + KEY);
        } catch (RateLimitException e) {
            throw Problem.unanswered("The Claude API is busy, or your account has reached its limit. Try again in a minute.");
        } catch (AnthropicServiceException e) {
            throw Problem.unanswered("The Claude API answered with error " + e.statusCode() + ".");
        } catch (AnthropicException | IllegalStateException e) {
            throw Problem.unanswered("The Claude API could not be reached, or its answer stopped early.");
        }
        BetaStopReason why = answer.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(why)) {
            throw Problem.unanswered("The model declined to answer this question.");
        }
        if (!BetaStopReason.END_TURN.equals(why)) {
            throw Problem.unanswered("The model did not finish its answer (" + why + "). Nothing was kept.");
        }
        return answer.content().stream().flatMap(c -> c.text().stream()).map(t -> t.text()).collect(Collectors.joining());
    }
}
