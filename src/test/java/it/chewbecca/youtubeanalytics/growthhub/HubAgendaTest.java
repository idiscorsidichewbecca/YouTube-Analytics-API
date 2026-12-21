package it.chewbecca.youtubeanalytics.growthhub;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubAgendaTest {
    private final GrowthHubStore.Schedule schedule=new GrowthHubStore.Schedule(1,LocalTime.of(9,10),LocalTime.of(19,0),true,1);

    @Test void quizEndsAtItalianMidnightEvenOnDstSunday() {
        var sunday=Instant.parse("2027-03-28T21:59:59Z");
        assertThat(HubAgenda.week(sunday)).isEqualTo(LocalDate.parse("2027-03-22"));
        assertThat(HubAgenda.expires(HubAgenda.week(sunday))).isEqualTo(sunday.plusSeconds(1));
        assertThat(HubAgenda.week(sunday.plusSeconds(1))).isEqualTo(LocalDate.parse("2027-03-29"));
    }
    @Test void agendaMatchesRole() {
        var quiz=HubAgenda.forMember("filippo",schedule);
        assertThat(quiz).extracting(HubAgenda.Slot::id).containsExactly("QUIZ","QUIZ_END");
        assertThat(quiz.getFirst().due(ZonedDateTime.parse("2026-12-21T08:03Z"))).isTrue();
        assertThat(quiz.getFirst().due(ZonedDateTime.parse("2026-12-21T07:59Z"))).isFalse();
        assertThat(HubAgenda.forMember("pietro",schedule)).extracting(HubAgenda.Slot::id).containsExactly("REPORT");
        for(String id:List.of("simone","nicola"))
            assertThat(HubAgenda.forMember(id,schedule)).extracting(HubAgenda.Slot::id)
                .containsExactly("EXPIRY","REPORT","RECENT","RESULTS","MID","HISTORICAL","EXECUTION");
        assertThat(HubAgenda.forMember("matteo-segalla",schedule)).isEmpty();
        var galli=HubAgenda.forMember("matteo-galli",schedule);
        assertThat(galli).extracting(HubAgenda.Slot::id)
            .containsExactly("EXPIRY","REPORT","RECENT","RESULTS","MID","HISTORICAL","EXECUTION","NEW_YOUTUBE_VIDEO");
        assertThat(galli.getLast().due(ZonedDateTime.parse("2026-12-21T08:03Z"))).isFalse();
    }
    @Test void anotherMemberCannotReadQuestionsOrSubscribeToQuiz() {
        var store=mock(GrowthHubStore.class);
        when(store.sessionMember("token")).thenReturn(new GrowthHubStore.Member("nicola","Nicola","SEO",true));
        when(store.schedule()).thenReturn(schedule);
        var quiz=new HubQuizController(store,Clock.systemUTC(),null);
        assertThatThrownBy(()->quiz.quiz("token")).isInstanceOf(ResponseStatusException.class);
        verify(store,never()).hubDatabase();
        var push=new HubPush(store,null,Clock.systemUTC(),null);
        assertThatThrownBy(()->push.save("token",new HubPush.Device("https://web.push.apple.com/path",Set.of("QUIZ"))))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->push.save("token",new HubPush.Device("https://web.push.apple.com/path",Set.of("NEW_YOUTUBE_VIDEO"))))
            .isInstanceOf(ResponseStatusException.class);
    }
    @Test void pushIsSignedForTheBrowserServiceAndHasNoPayload() throws Exception {
        for(String invalid:List.of("https://localhost/a","https://web.push.apple.com.example.org/a","http://fcm.googleapis.com/a","https://user@web.push.apple.com/a"))
            assertThatThrownBy(()->HubPush.endpoint(invalid)).isInstanceOf(ResponseStatusException.class);
        var key=new ECKeyGenerator(Curve.P_256).generate();
        var req=HubPush.pushRequest(HubPush.endpoint("https://web.push.apple.com/test"),key,Instant.now());
        var auth=req.headers().firstValue("Authorization").orElseThrow();
        var jwt=SignedJWT.parse(auth.substring("vapid t=".length(),auth.indexOf(',')));
        assertThat(jwt.verify(new ECDSAVerifier(key.toPublicJWK()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("https://web.push.apple.com");
        assertThat(req.bodyPublisher().orElseThrow().contentLength()).isZero();
        assertThat(Base64.getUrlDecoder().decode(HubPush.publicKey(key))).hasSize(65);
    }
}
