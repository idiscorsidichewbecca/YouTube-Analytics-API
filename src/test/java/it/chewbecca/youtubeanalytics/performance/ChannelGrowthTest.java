package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.client.YouTubeAnalyticsClient;
import it.chewbecca.youtubeanalytics.client.YouTubeDataClient.VideoMetadata;
import it.chewbecca.youtubeanalytics.config.YoutubeProperties;
import it.chewbecca.youtubeanalytics.service.ShortsClassifier;
import it.chewbecca.youtubeanalytics.service.YoutubeCatalogService;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static it.chewbecca.youtubeanalytics.client.YouTubeStudioClient.DATA;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChannelGrowthTest {
    @Test void chaptersMustStartAtZeroAndLastAtLeastTenSeconds() {
        var chapters = List.of(new ChannelGrowthService.Chapter(0,"Introduzione"),
                new ChannelGrowthService.Chapter(15,"Thrawn"),
                new ChannelGrowthService.Chapter(90,"Conclusioni"));
        assertThat(ChannelGrowthService.chapterLines(chapters,100))
                .isEqualTo("0:00 Introduzione\n0:15 Thrawn\n1:30 Conclusioni");
        assertThatThrownBy(() -> ChannelGrowthService.chapterLines(chapters,99))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChannelGrowthService.chapterLines(List.of(
                new ChannelGrowthService.Chapter(1,"A"),new ChannelGrowthService.Chapter(20,"B"),
                new ChannelGrowthService.Chapter(40,"C")),60)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void affiliatesRejectLookalikeHostsAndUserinfo() {
        ChannelGrowthService.validateAffiliate(new ChannelGrowthService.Affiliate("Romanzo","https://www.amazon.it/dp/123?tag=example"));
        for (String invalid : List.of("http://amazon.it/dp/123","https://amazon.it.evil.example/dp/123",
                "https://amazon.it@evil.example/dp/123","https://evil.example@www.amazon.it/dp/123")) {
            assertThatThrownBy(() -> ChannelGrowthService.validateAffiliate(new ChannelGrowthService.Affiliate("Romanzo",invalid)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void genericFranchiseWordsDoNotCreateMatches() {
        assertThat(ChannelGrowthService.keywords("STAR WARS: la vera storia di THRAWN",List.of("Ahsoka","Star Wars")))
                .contains("thrawn","ahsoka").doesNotContain("star","wars","storia");
    }

    @Test void relaunchOnlyUsesQualifiedSourceTrafficAndVerifiableSharedTopics() {
        var clock = Clock.fixed(Instant.parse("2026-12-09T15:00:00Z"), ZoneOffset.UTC);
        var catalog = mock(YoutubeCatalogService.class);
        var analytics = mock(YouTubeAnalyticsClient.class);
        var classifier = new ShortsClassifier(new YoutubeProperties(28, 180, true, LocalDate.of(2020, 9, 1), 50, List.of(), List.of()));
        var service = new ChannelGrowthService(catalog, analytics, classifier, null, null, clock);
        var source = video("fresh000001", "Ordine 66 nel Canon", "https://youtu.be/linked00001", "2026-11-29");
        var old = video("older000001", "Chi è sopravvissuto all’Ordine 66", "", "2025-02-15");
        var conflict = video("legend00001", "Ordine 66 in Legends", "", "2025-02-15");
        var linked = video("linked00001", "I cloni dell’Ordine 66", "", "2025-03-16");
        var broadMatch = video("broad000001", "Jedi e Sith nella storia di Star Wars", "", "2025-04-16");
        var quiet = video("quiet000001", "Ordine 66 e i cloni", "", "2026-11-27");
        when(catalog.videos()).thenReturn(List.of(source, old, conflict, linked, broadMatch, quiet));
        var end = LocalDate.of(2026, 12, 6);
        when(analytics.advisorViewTotals(anyList(), eq(end.minusDays(27)), eq(end)))
                .thenReturn(Map.of(source.videoId(), 130L, quiet.videoId(), 12L));

        var matches = service.relaunchCandidates(Set.of());
        assertThat(matches).singleElement().satisfies(item -> {
            assertThat(item.sourceId()).isEqualTo(source.videoId());
            assertThat(item.destinationId()).isEqualTo(old.videoId());
            assertThat(item.destinationViews()).isNull();
            assertThat(item.common()).containsExactly("ordine66");
        });
        verify(analytics, times(1)).advisorViewTotals(anyList(), eq(end.minusDays(27)), eq(end));
        assertThat(service.relaunchCandidates(Set.of(source.videoId()))).isEmpty();
    }

    private static VideoMetadata video(String id, String title, String description, String day) {
        return new VideoMetadata(id, title, description, Instant.parse(day + "T12:00:00Z"), Duration.ofMinutes(8),
                null, List.of(), "24", "none", "public", false, false, 0, 0, 0, true);
    }

    @Test void timedCaptionTranslationMustPreserveEveryCueBoundary() {
        String source = "WEBVTT\nKind: captions\nLanguage: it\n\n00:00:00.000 --> 00:00:02.500 align:start\nCiao\n\n00:00:02.500 --> 00:00:05.000\nAhsoka\n";
        var cues = TimedCaptionGrowthService.parse(source);
        assertThat(cues).hasSize(2);
        assertThat(cues.getFirst().endMs()).isEqualTo(2500);
        var translated = List.of(new TimedCaptionGrowthService.Cue(0,2500,"Hello"),
                new TimedCaptionGrowthService.Cue(2500,5000,"Ahsoka"));
        TimedCaptionGrowthService.verifyTiming(cues,translated);
        assertThat(TimedCaptionGrowthService.parse(TimedCaptionGrowthService.render(translated))).isEqualTo(translated);
        assertThatThrownBy(() -> TimedCaptionGrowthService.verifyTiming(cues,List.of(
                new TimedCaptionGrowthService.Cue(0,2499,"Hello"),translated.getLast())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void playlistCreateRequiresExactOneShotConfirmation() throws Exception {
        var json = new ObjectMapper();
        var youtube = mock(YouTubeStudioClient.class);
        var tokens = mock(GoogleAccessTokenService.class,RETURNS_DEEP_STUBS);
        when(tokens.requireCredential().getChannelId()).thenReturn("owner");
        when(youtube.get(eq(DATA),eq("playlists"),anyMap())).thenReturn(json.readTree("{\"items\":[]}"));
        when(youtube.write(eq(DATA),eq("playlists"),anyMap(),any(),eq(false),isNull()))
                .thenReturn(json.readTree("{\"id\":\"PL123\"}"));
        var service = new GrowthChannelChanges(youtube,tokens,json,false);
        var draft = service.prepareCreate("Thrawn","", "private");
        assertThatThrownBy(() -> service.apply(draft.id(),"incorrect",false)).isInstanceOf(IllegalArgumentException.class);
        verify(youtube,never()).write(anyString(),anyString(),anyMap(),any(),anyBoolean(),nullable(String.class));
        assertThat(service.apply(draft.id(),draft.confirmation(),true)).isEqualTo(
                Map.of("draftId",draft.id(),"status","DRY_RUN","action","PLAYLIST_CREATE"));
        verify(youtube,never()).write(anyString(),anyString(),anyMap(),any(),anyBoolean(),nullable(String.class));
        assertThat(service.apply(draft.id(),draft.confirmation(),false)).isEqualTo(
                Map.of("draftId",draft.id(),"status","APPLIED","action","PLAYLIST_CREATE","youtubeId","PL123"));
        assertThatThrownBy(() -> service.apply(draft.id(),draft.confirmation(),false)).isInstanceOf(IllegalArgumentException.class);
        verify(youtube,times(1)).write(eq(DATA),eq("playlists"),eq(Map.of("part","snippet,status")),any(),eq(false),isNull());
    }

    @Test void localizationRejectsConcurrentChangesAndExistingLanguage() throws Exception {
        var json = new ObjectMapper();
        var youtube = mock(YouTubeStudioClient.class);
        var tokens = mock(GoogleAccessTokenService.class,RETURNS_DEEP_STUBS);
        when(tokens.requireCredential().getChannelId()).thenReturn("owner");
        var first = json.readTree("""
                {"items":[{"id":"abcdefghijk","etag":"v1","snippet":{"channelId":"owner","title":"Titolo","defaultLanguage":"it"},
                "localizations":{"fr":{"title":"Titre","description":"FR"}}}]}
                """);
        var changed = json.readTree(first.toString().replace("v1","v2"));
        when(youtube.get(eq(DATA),eq("videos"),anyMap())).thenReturn(first,first,changed);
        var service = new GrowthChannelChanges(youtube,tokens,json,false);
        assertThatThrownBy(() -> service.prepareLocalization("abcdefghijk","fr",null,"Titre",""))
                .isInstanceOf(IllegalArgumentException.class);
        var draft = service.prepareLocalization("abcdefghijk","en",null,"Title","Description");
        assertThatThrownBy(() -> service.apply(draft.id(),draft.confirmation(),false)).isInstanceOf(IllegalStateException.class);
        verify(youtube,never()).write(anyString(),anyString(),anyMap(),any(),anyBoolean(),nullable(String.class));
    }

    @Test void localizationPreservesOtherLanguages() throws Exception {
        var json = new ObjectMapper();
        var youtube = mock(YouTubeStudioClient.class);
        var tokens = mock(GoogleAccessTokenService.class,RETURNS_DEEP_STUBS);
        when(tokens.requireCredential().getChannelId()).thenReturn("owner");
        var first = json.readTree("""
                {"items":[{"id":"abcdefghijk","etag":"v1","snippet":{"channelId":"owner","title":"Titolo","defaultLanguage":"it"},
                "localizations":{"fr":{"title":"Titre","description":"FR"}}}]}
                """);
        when(youtube.get(eq(DATA),eq("videos"),anyMap())).thenReturn(first);
        when(youtube.write(eq(DATA),eq("videos"),eq(Map.of("part","localizations")),any(),eq(true),eq("v1")))
                .thenAnswer(invocation -> {
                    var body = json.valueToTree(invocation.getArgument(3));
                    assertThat(body.path("localizations").path("fr").path("title").asText()).isEqualTo("Titre");
                    assertThat(body.path("localizations").path("en").path("title").asText()).isEqualTo("Title");
                    return json.readTree("{\"id\":\"abcdefghijk\"}");
                });
        var service = new GrowthChannelChanges(youtube,tokens,json,false);
        var draft = service.prepareLocalization("abcdefghijk","en",null,"Title","Description");
        service.apply(draft.id(),draft.confirmation(),false);
        verify(youtube).write(eq(DATA),eq("videos"),eq(Map.of("part","localizations")),any(),eq(true),eq("v1"));
    }
}
