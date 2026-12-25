package com.digithink.zsretail.core.security;

import java.security.Principal;

import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;

@Configuration
@Order(1)
@EnableWebSecurity
@EnableGlobalMethodSecurity(prePostEnabled = true)
public class SecurityConfig extends WebSecurityConfigurerAdapter {

	/**
	 * 3.6.0 test round 2: a request without a token on a protected path answers 401 ("sign in"), with the JSON error
	 * body Spring wrote for the 403 of before. A token refused is 401 too ({@link JWTAuthorizationFilter}); 403 stays for
	 * a signed-in user without the right. 3.12.0: a refused token's 401 says why ({"error", "code"}, {@link SignInRefusal}).
	 */
	static final AuthenticationEntryPoint NO_TOKEN = (request, response, e) -> {
		SignInRefusal refusal = (SignInRefusal) request.getAttribute(JWTAuthorizationFilter.REFUSAL);
		if (refusal == null) {
			response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized");
		} else {
			JWTAuthorizationFilter.answer(response, HttpServletResponse.SC_UNAUTHORIZED, refusal.name(), refusal.getText());
		}
	};

	@Autowired
	private UserDetailsServiceImpl userDetailsService;

	@Autowired
	private BCryptPasswordEncoder bCryptPasswordEncoder;

	@Autowired
	private LicenseFilter licenseFilter;

	@Autowired
	private ApplicationModeService applicationModeService;

	@Autowired
	private JwtTokens jwtTokens;

	/** 3.12.0: the passwords given at the installation are changed at the sign-in. */
	@Autowired
	private FactoryPasswords factoryPasswords;

	/** 3.4.0, event log step 3: the login events. Lazy: resolved at the first login, never a cycle at the start. */
	@Autowired
	@Lazy
	private AccessEvents accessEvents;

	@Autowired
	@Override
	protected void configure(AuthenticationManagerBuilder auth) throws Exception {
		auth.userDetailsService(userDetailsService).passwordEncoder(bCryptPasswordEncoder);
	}

	@Override
	protected void configure(HttpSecurity http) throws Exception {
		// 3.4.0, event log step 3: no default LogoutFilter (it answered /logout with a redirect): POST /logout is
		// LogoutAPI, which writes the LOGOUT event
		http.csrf().disable().logout().disable().headers().frameOptions().sameOrigin().and().sessionManagement()
				.sessionCreationPolicy(SessionCreationPolicy.STATELESS).and().authorizeRequests()
				.antMatchers("/login/**", "/config", "/license/**",
						"/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
				.permitAll()
				// Read without a sign-in, changed with one (3.12.0). An image: the browser loads it by itself, without a token
				.antMatchers(HttpMethod.GET, "/company-info", "/item-image/**").permitAll().anyRequest().authenticated().and()
				// 3.6.0 test round 2: no token on a protected path is 401 (before, Spring's default 403)
				.exceptionHandling().authenticationEntryPoint(NO_TOKEN).and()
				.addFilter(new JWTAuthenticationFilter(authenticationManagerBean(), applicationModeService, accessEvents,
						jwtTokens, factoryPasswords))
				.addFilterBefore(new JWTAuthorizationFilter(jwtTokens), UsernamePasswordAuthenticationFilter.class);

		// License filter runs after JWT auth so we have the authenticated user context when needed
		http.addFilterAfter(licenseFilter, UsernamePasswordAuthenticationFilter.class);
	}

	@Bean
	@Override
	public AuthenticationManager authenticationManagerBean() throws Exception {
		return super.authenticationManagerBean();
	}

	@Bean
	public Principal getPrincipal() {
		return SecurityContextHolder.getContext().getAuthentication();
	}
}
