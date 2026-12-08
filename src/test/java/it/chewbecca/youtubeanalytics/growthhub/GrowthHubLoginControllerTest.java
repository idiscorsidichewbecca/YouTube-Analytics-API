package it.chewbecca.youtubeanalytics.growthhub;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.http.HttpStatus.FORBIDDEN;

class GrowthHubLoginControllerTest {
    @Test void onlyAdminCanIssueInvitations() {
        var store=mock(GrowthHubStore.class);
        var controller=new GrowthHubLoginController(store,mock(GrowthHubCoordinator.class));
        doThrow(new ResponseStatusException(FORBIDDEN)).when(store).requireHubAdmin("member-token");
        assertThatThrownBy(()->controller.invite("member-token","nicola")).isInstanceOf(ResponseStatusException.class);
        verify(store,never()).issueInvite(any(),anyBoolean());
    }
    @Test void unauthorizedLoginIsNotInternalServerError() {
        var handler=new GrowthHubExceptionHandler();
        assertThat(handler.status(new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,"Credenziali non valide")).getStatusCode().value()).isEqualTo(401);
    }
    @Test void cannotReadAdminProfilesWithoutAuthorizedSession() {
        var store=mock(GrowthHubStore.class);
        var coordinator=mock(GrowthHubCoordinator.class);
        var controller=new GrowthHubLoginController(store,coordinator);
        doThrow(new ResponseStatusException(FORBIDDEN)).when(store).requireHubAdmin("member-token");
        assertThatThrownBy(()->controller.members("member-token")).isInstanceOf(ResponseStatusException.class);
        verify(store,never()).members();
    }
    @Test void cannotProvisionWithoutAuthorizedAdmin() {
        var store=mock(GrowthHubStore.class);
        var controller=new GrowthHubLoginController(store,mock(GrowthHubCoordinator.class));
        doThrow(new ResponseStatusException(FORBIDDEN)).when(store).requireHubAdmin("member-token");
        assertThatThrownBy(()->controller.provision("member-token","nicola",new GrowthHubLoginController.Password("test-only-value-001")))
                .isInstanceOf(ResponseStatusException.class);
        verify(store,never()).provisionLogin(any(),any(),anyBoolean());
    }
    @Test void teamEndpointRequiresPasswordBackedSession() {
        var store=mock(GrowthHubStore.class);
        var controller=new GrowthHubTeamController(store);
        when(store.sessionMember("initial-token")).thenThrow(new ResponseStatusException(FORBIDDEN));
        assertThatThrownBy(()->controller.me("initial-token")).isInstanceOf(ResponseStatusException.class);
        verify(store,never()).overview(any());
    }
}
