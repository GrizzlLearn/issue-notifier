package ru.my.rest;

import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.api.DelegationService;
import ru.my.model.DelegationInfo;
import tools.jackson.databind.ObjectMapper;

import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static ru.my.rest.TestResponses.entity;
import static ru.my.rest.TestResponses.status;

@RunWith(MockitoJUnitRunner.class)
public class UserDelegationResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private UserManager userManager;
    @Mock private DelegationService delegationService;

    private UserDelegationResource resource;
    private final MockApplicationUser user = new MockApplicationUser("jdoe");
    private final MockApplicationUser bob = new MockApplicationUser("bob");
    private final MockApplicationUser carol = new MockApplicationUser("carol");

    @Before
    public void setUp() {
        resource = new UserDelegationResource(authContext, userManager, delegationService);
    }

    @Test
    public void readsDelegateKeysFromJson() {
        DelegationDto dto = new ObjectMapper().readValue(
                """
                {"toUserKeys":["bob"],"activeUntil":"2026-12-31"}
                """, DelegationDto.class);

        assertEquals(List.of("bob"), dto.getToUserKeys());
        assertEquals("2026-12-31", dto.getActiveUntil());
    }

    // --- GET ---

    @Test
    public void getReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, status(resource.get()));
    }

    @Test
    public void getReturnsEmptyDtoWhenNoDelegation() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(delegationService.getDelegation(user)).thenReturn(Optional.empty());

        try (Response response = resource.get()) {

            assertEquals(200, response.getStatus());
            DelegationDto dto = (DelegationDto) response.getEntity();
            assertEquals(List.of(), dto.getToUserKeys());
            assertNull(dto.getActiveUntil());
        }
    }

    @Test
    public void getReturnsDelegationWithDate() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        Instant until = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant();
        when(delegationService.getDelegation(user)).thenReturn(Optional.of(new DelegationInfo(List.of("bob"), until)));

        try (Response response = resource.get()) {

            assertEquals(200, response.getStatus());
            DelegationDto dto = (DelegationDto) response.getEntity();
            assertEquals(List.of("bob"), dto.getToUserKeys());
            assertEquals("2026-12-31", dto.getActiveUntil());
        }
    }

    @Test
    public void getReturnsMultipleDelegates() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(delegationService.getDelegation(user))
                .thenReturn(Optional.of(new DelegationInfo(List.of("bob", "carol"), null)));

        try (Response response = resource.get()) {

            DelegationDto dto = (DelegationDto) response.getEntity();
            assertEquals(List.of("bob", "carol"), dto.getToUserKeys());
        }
    }

    @Test
    public void getReturnsDelegationWithNullDate() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(delegationService.getDelegation(user)).thenReturn(Optional.of(new DelegationInfo(List.of("bob"), null)));

        try (Response response = resource.get()) {

            assertEquals(200, response.getStatus());
            DelegationDto dto = (DelegationDto) response.getEntity();
            assertNull(dto.getActiveUntil());
        }
    }

    // --- PUT ---

    @Test
    public void putReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, status(resource.set(new DelegationDto(List.of("bob"), null))));
    }

    @Test
    public void putReturns400WhenToUserKeysIsEmpty() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        assertEquals(400, status(resource.set(new DelegationDto(List.of(), null))));
        assertEquals(400, status(resource.set(new DelegationDto(null, null))));
    }

    @Test
    public void putReturns404WhenDelegateNotFound() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("unknown")).thenReturn(null);
        assertEquals(404, status(resource.set(new DelegationDto(List.of("unknown"), null))));
    }

    @Test
    public void putReturns404WhenOneOfSeveralDelegatesNotFound() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);
        when(userManager.getUserByKey("unknown")).thenReturn(null);
        assertEquals(404, status(resource.set(new DelegationDto(List.of("bob", "unknown"), null))));
    }

    @Test
    public void putSetsDelegationWithoutDate() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);

        assertEquals(204, status(resource.set(new DelegationDto(List.of("bob"), null))));
        verify(delegationService).setDelegation(user, List.of(bob), null);
    }

    @Test
    public void putSetsDelegationWithMultipleDelegates() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);
        when(userManager.getUserByKey("carol")).thenReturn(carol);

        assertEquals(204, status(resource.set(new DelegationDto(List.of("bob", "carol"), null))));
        verify(delegationService).setDelegation(user, List.of(bob, carol), null);
    }

    @Test
    public void putSetsDelegationWithDate() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);

        assertEquals(204, status(resource.set(new DelegationDto(List.of("bob"), "2026-09-01"))));
        verify(delegationService).setDelegation(eq(user), eq(List.of(bob)), notNull());
    }

    @Test
    public void putReturns400WhenDateFormatIsInvalid() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);
        assertEquals(400, status(resource.set(new DelegationDto(List.of("bob"), "31.12.2026"))));
    }

    @Test
    public void putReturns400WhenServiceRejectsSelfDelegation() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("jdoe")).thenReturn(user);
        doThrow(new IllegalArgumentException("Нельзя делегировать уведомления самому себе"))
                .when(delegationService).setDelegation(eq(user), eq(List.of(user)), any());

        assertEquals(400, status(resource.set(new DelegationDto(List.of("jdoe"), null))));
    }

    /** Делегирование пережило увольнение делегата — говорим об этом сразу. */
    @Test
    public void putReturns400WhenDelegateIsInactive() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        bob.setActive(false);
        when(userManager.getUserByKey("bob")).thenReturn(bob);

        assertEquals(400, status(resource.set(new DelegationDto(List.of("bob"), null))));
        verify(delegationService, never()).setDelegation(any(), any(), any());
    }

    // --- DELETE ---

    @Test
    public void deleteReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, status(resource.remove()));
    }

    @Test
    public void deleteRemovesDelegationAndReturns204() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        assertEquals(204, status(resource.remove()));
        verify(delegationService).removeDelegation(user);
    }
    /** Выбранный день окончания входит в работу: срок — конец этого дня, а не начало. */
    @Test
    public void putStoresEndOfChosenDay() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(new MockApplicationUser("bob"));

        assertEquals(204, status(resource.set(new DelegationDto(List.of("bob"), "2026-10-05"))));
        verify(delegationService).setDelegation(eq(user), anyList(),
                eq(java.time.LocalDate.parse("2026-10-06")
                        .atStartOfDay(java.time.ZoneOffset.UTC).toInstant()));
    }

    @Test
    public void putReturns400WhenTooManyDelegates() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i <= UserDelegationResource.MAX_DELEGATES; i++) {
            many.add("user" + i);
        }
        // предел проверяется до поиска пользователей — лишние ключи даже не резолвим

        assertEquals(400, status(resource.set(new DelegationDto(many, null))));
        verify(delegationService, never()).setDelegation(any(), anyList(), any());
    }

    @Test
    public void delegationDateSurvivesSaveReadSave() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userManager.getUserByKey("bob")).thenReturn(bob);
        Instant until = Instant.parse("2027-01-01T00:00:00Z");
        when(delegationService.getDelegation(user))
                .thenReturn(Optional.of(new DelegationInfo(List.of("bob"), until)));

        assertEquals(204, status(resource.set(new DelegationDto(List.of("bob"), "2026-12-31"))));
        DelegationDto loaded = (DelegationDto) entity(resource.get());
        assertEquals("2026-12-31", loaded.getActiveUntil());
        assertEquals(204, status(resource.set(loaded)));
        verify(delegationService, times(2)).setDelegation(user, List.of(bob), until);
    }

}
