package com.hims.config;

import com.hims.jwt.JwtAuthenticationEntryPoint;
import com.hims.jwt.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.client.RestTemplate;

@Configuration
@RequiredArgsConstructor
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationEntryPoint point;
    private final UserDetailsService userDetailsService;
    private final JwtAuthenticationFilter filter;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
//                .cors(cors -> cors.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health/readiness").permitAll()
                        .requestMatchers(AUTH_WHITELIST).permitAll()  // Swagger paths
                        .requestMatchers("/authController/login").permitAll()
                        .requestMatchers("/authController/refreshToken").permitAll()
                        .requestMatchers("/authController/getUsersRole/{userName}").permitAll()
                        .requestMatchers("/apiTest/getTest").permitAll()
                       .requestMatchers("/api/v1/abdm/**").permitAll()
                        .requestMatchers("/users/**").permitAll()
                        .requestMatchers("/patient/**").permitAll()
                        .requestMatchers("/uploads/**").permitAll()
//                        .requestMatchers("/**").permitAll()
                        .requestMatchers("master/user-departments/**").permitAll()
                        .requestMatchers("/mobileController/mLogin").permitAll()
                        .requestMatchers("/mobileController/verifyOtp").permitAll()
                        .requestMatchers("/mobileController/refreshToken").permitAll()
                        .requestMatchers("/mobileController/forgotPatientPassword").permitAll()
                        .requestMatchers("/mobileController/patientPasswordLogin").permitAll()
                        .requestMatchers("/mobileController/resetPatientPassword").permitAll()
                        .requestMatchers("/mobileController/patientsForActivation").permitAll()
                        .requestMatchers("/mobileController/sendPatientActivationOtp").permitAll()
                        .requestMatchers("/mobileController/verifyPatientActivationOtp").permitAll()
                        .requestMatchers("report/**").permitAll()
                        .requestMatchers("/uploads/**").permitAll()
                        .requestMatchers("/userType/**").permitAll()
                        .requestMatchers("/app/**").permitAll()
                        .requestMatchers("/masterController/searchAirport/{query}").permitAll()
                        .requestMatchers("/masterController/frequentAirport").permitAll()
                        .requestMatchers("/authController/getEmpName/{empCode}").permitAll()
                        .requestMatchers("/authController/create-first-users").permitAll()
                        .requestMatchers("/fileController/upload").permitAll()
                        .requestMatchers("/gender/**").permitAll()
                        .requestMatchers("/relation/**").permitAll()
                        .requestMatchers("/marital-status/**").permitAll()
                        .requestMatchers("/religion/**").permitAll()
                        .requestMatchers("/district/**").permitAll()
                        .requestMatchers("/state/**").permitAll()
                        .requestMatchers("/country/**").permitAll()
                        .requestMatchers("/hospital/**").permitAll()
                        .requestMatchers("/department/**").permitAll()
                        .requestMatchers("/applications/**").permitAll()
                        .requestMatchers("/mas-applications/**").permitAll()
                        .requestMatchers("/mas-templates/**").permitAll()
                        .requestMatchers("/template-applications/**").permitAll()
                        .requestMatchers("/department-type/**").permitAll()
                        .requestMatchers("/opd-session/**").permitAll()
                        .requestMatchers("/relation/**").permitAll()
                        .requestMatchers("/blood-group/**").permitAll()
                        .requestMatchers("/roles/**").permitAll()
                        .requestMatchers("/religion/**").permitAll()
                        .requestMatchers("/role-template/**").permitAll()
                        .requestMatchers("/user-departments/**").permitAll()
                        .requestMatchers("/identification-types/**").permitAll()
                        .requestMatchers("/v3/**", "/swagger-ui/**").permitAll()
                        .requestMatchers("/master/mas-common-status/**").permitAll()
                        .requestMatchers("/api/hiecm/**").permitAll()
                        .requestMatchers("DgMasInvestigation/price-details").permitAll()
                        .requestMatchers(
                                "/api/v3/hip/**",
                                "/api/v3/hiu/**",
                                "/api/v3/link/**",
                                "/api/v3/links/**",
                                "/api/hiecm/**",
                                "/v3/hip/**",
                                "/api/v3/patients/sms/**",
                                "/api/v1/abdm/m2/link/sms-notify/**",
                                "/api/v3/consent/**"
                        ).permitAll()
                        .requestMatchers("DgMasInvestigation/price-details").permitAll()
                        .requestMatchers("/mobileController/getAllDoctorBySpecialityWise").permitAll()
                        .requestMatchers("/master/department/allForDropdowns").permitAll()
                        .requestMatchers("/mobileController/getDoctorDetailById").permitAll()
                        .requestMatchers("/MobilePrivacy/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex.authenticationEntryPoint(point))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        http.addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static final String[] AUTH_WHITELIST = {
            // Swagger paths
            "/swagger-resources/**",
            "/swagger-ui.html",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/webjars/**",
            "/swagger-resources/**",
            "/swagger-resources/configuration/security",
            "/api/payment/razorpay/webhook"
    };

    @Bean
    public DaoAuthenticationProvider daoAuthenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();  // Define the PasswordEncoder bean
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration builder) throws Exception {
        return builder.getAuthenticationManager();
    }

    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }
}
