package io.rbgs.api.foundation;

import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import io.rbgs.api.emailnotifications.feedback.EmailFeedbackController;
import io.rbgs.api.emailnotifications.feedback.ResendFeedbackController;

import io.rbgs.api.identity.Account;
import io.rbgs.api.identity.AccountAuthorizationManager;
import io.rbgs.api.identity.AccountService;
import io.rbgs.api.ratings.LeaderboardController;
import io.rbgs.api.characters.PublicCharacterController;
import io.rbgs.api.characters.CharacterSearchController;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.boot.session.autoconfigure.DefaultCookieSerializerCustomizer;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

@Configuration
public class SecurityConfiguration {
    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        // Persist provider credentials together with each browser's authentication.
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    DefaultCookieSerializerCustomizer sessionCookieSerializerCustomizer() {
        // Keep the raw JSESSIONID contract used by the local API-client handoff.
        return serializer -> serializer.setUseBase64Encoding(false);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            ObjectProvider<ClientRegistrationRepository> registrations,
            ObjectProvider<AccountService> accountServices,
            Environment environment,
            @Value("${rbgs.auth.web-origin:}") String webOrigin) throws Exception {
        boolean local = environment.acceptsProfiles(Profiles.of("local"));
        http.authorizeHttpRequests(authorize -> {
            if (local && environment.acceptsProfiles(Profiles.of("soloq-lab"))) {
                authorize.requestMatchers("/api/v1/local/soloq/**", "/api/v1/local/soloq", "/api/v1/local/premade/**", "/api/v1/local/premade").permitAll();
                authorize.requestMatchers(request -> request.getDispatcherType()==jakarta.servlet.DispatcherType.ASYNC
                        && (request.getRequestURI().equals("/api/v1/local/soloq/events")||request.getRequestURI().equals("/api/v1/local/premade/events"))).permitAll();
            }
            if (local) {
                authorize.requestMatchers(HttpMethod.GET, "/api/v1/auth/api-client", "/api/v1/auth/api-client/login").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/api-client/approve").access(new AccountAuthorizationManager(accountServices, null, false));
                if (environment.getProperty("rbgs.rating.enabled", Boolean.class, false)) {
                    authorize.requestMatchers(HttpMethod.GET, LeaderboardController.LOCAL_PATH, LeaderboardController.LOCAL_PROFILE_PATH).permitAll();
                }
            }
            authorize.requestMatchers(HttpMethod.GET, PublicCharacterController.PATH, CharacterSearchController.PATH).permitAll();
            if (environment.getProperty("rbgs.leaderboard.public-enabled", Boolean.class, false)) {
                authorize.requestMatchers(HttpMethod.GET, LeaderboardController.PATH, LeaderboardController.PROFILE_PATH).permitAll();
            }
            authorize.requestMatchers(request -> request.getDispatcherType() == jakarta.servlet.DispatcherType.ASYNC
                    && (request.getRequestURI().equals("/api/v1/me/group-events")||request.getRequestURI().equals("/api/v1/me/solo-queue/events")
                        ||request.getRequestURI().equals("/api/v1/me/premade-queue/events"))).permitAll();
            authorize.requestMatchers(HttpMethod.POST, EmailFeedbackController.PATH, ResendFeedbackController.PATH).permitAll()
                .requestMatchers("/api/v1/health", "/api/v1/readiness", "/openapi/v1.yaml", "/actuator/health", "/actuator/prometheus").permitAll()
                .requestMatchers("/api/v1/auth/me").access(new AccountAuthorizationManager(accountServices, null, true))
                .requestMatchers("/api/v1/me/avatar-preference").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers("/api/v1/me/solo-queue", "/api/v1/me/solo-queue/**").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers("/api/v1/me/premade-queue", "/api/v1/me/premade-queue/**").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers(HttpMethod.GET, "/api/v1/matches/*/result", "/api/v1/capture-tests/*/result").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers(HttpMethod.GET, "/api/v1/me/matches", "/api/v1/me/matches/*").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers(HttpMethod.POST, "/api/v1/me/matches/*/disputes", "/api/v1/me/matches/*/disputes/replies", "/api/v1/me/matches/*/read").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers("/api/v1/season-notifications", "/api/v1/season-notifications/confirm", "/api/v1/season-notifications/unsubscribe").permitAll()
                .requestMatchers("/api/v1/groups/**", "/api/v1/me/group", "/api/v1/me/group-events", "/api/v1/me/group-invitations/**", "/api/v1/characters/me", "/api/v1/play/context", "/api/v1/me/selection", "/api/v1/me/premade-selection", "/api/v1/me/play-character", "/api/v1/device-pairings/approve", "/api/v1/device-pairings/browser/**", "/api/v1/device-launches", "/api/v1/device-launches/*", "/api/v1/devices/**").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers("/api/v1/characters/regions").access(new AccountAuthorizationManager(accountServices, null, false))
                .requestMatchers("/api/v1/tester/**").access(new AccountAuthorizationManager(accountServices, "TESTER", false))
                .requestMatchers("/api/v1/moderation/accounts", "/api/v1/moderation/accounts/**").access(new AccountAuthorizationManager(accountServices, "ADMIN", false))
                .requestMatchers("/api/v1/moderation/**").access(new AccountAuthorizationManager(accountServices, "MODERATOR", false))
                .anyRequest().denyAll();
        });
        var csrfCookies=CookieCsrfTokenRepository.withHttpOnlyFalse();
        if (local && environment.acceptsProfiles(Profiles.of("soloq-lab"))) csrfCookies.setCookieName("RBGS_SOLOQ_LAB_XSRF");
        http.csrf(csrf -> csrf.ignoringRequestMatchers(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, EmailFeedbackController.PATH),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, ResendFeedbackController.PATH))
                .csrfTokenRepository(csrfCookies)
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()));
        http.httpBasic(AbstractHttpConfigurer::disable);
        http.formLogin(AbstractHttpConfigurer::disable);
        http.exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint((request, response, error) -> writeProblem(response, 401, "Unauthorized"))
                .accessDeniedHandler((request, response, error) -> writeProblem(response, 403, "Forbidden")));

        if (registrations.getIfAvailable() != null) {
            String successUrl = webOrigin.isBlank() ? "/" : webOrigin + "/";
            String failureUrl = webOrigin.isBlank() ? "/?auth=failed" : webOrigin + "/?auth=failed";
            AccountService accounts = accountServices.getObject();
            OidcUserService delegate = new OidcUserService();
            http.oauth2Login(login -> login
                    .userInfoEndpoint(userInfo -> userInfo.oidcUserService(request -> {
                        var user = delegate.loadUser(request);
                        String issuer = user.getIdToken().getIssuer().toString();
                        String subject = user.getSubject();
                        String displayName = user.getClaimAsString("battletag");
                        if (displayName == null || displayName.isBlank()) {
                            displayName = "Battle.net player";
                        }
                        if (displayName.length() > 100) {
                            throw new OAuth2AuthenticationException(new OAuth2Error("invalid_user_info"));
                        }
                        Account account = accounts.upsert(issuer, subject, displayName);
                        if (!"ACTIVE".equals(account.status())) {
                            throw new OAuth2AuthenticationException(new OAuth2Error("account_suspended"));
                        }
                        return new DefaultOidcUser(
                                List.of(new SimpleGrantedAuthority("ROLE_" + account.role())),
                                user.getIdToken(), user.getUserInfo(), "sub");
                    }))
                    .successHandler((request, response, authentication) -> {
                        var session = request.getSession(false);
                        boolean apiClient = local && session != null && Boolean.TRUE.equals(session.getAttribute(io.rbgs.api.identity.ApiClientLoginController.RETURN_TO_API_CLIENT));
                        if (apiClient) session.removeAttribute(io.rbgs.api.identity.ApiClientLoginController.RETURN_TO_API_CLIENT);
                        response.sendRedirect(apiClient ? "/api/v1/auth/api-client" : successUrl);
                    })
                    .failureUrl(failureUrl));
            http.logout(logout -> logout.logoutUrl("/api/v1/auth/logout")
                    .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)));
        }
        return http.build();
    }

    private static void writeProblem(HttpServletResponse response, int status, String title) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status + "}");
    }

    @Bean
    UserDetailsService userDetailsService() {
        return username -> { throw new UsernameNotFoundException("No local users are configured"); };
    }
}
