package com.hims.jwt;

import com.hims.entity.Patient;
import com.hims.entity.repository.PatientRepository;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.util.AntPathMatcher;

import java.io.IOException;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    @Autowired
    private JwtHelper jwtHelper;

    @Autowired
    private UserDetailsService userDetailsService;

    @Autowired
    private PatientRepository patientRepository;

    @Autowired
    private TokenBlacklistService tokenBlacklistService;

    private final AntPathMatcher pathMatcher = new AntPathMatcher();


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        try {
//            if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
//                handlePreflightRequest(response);
//                return;
//            }

            String authorizationHeader = request.getHeader("Authorization");

            if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {

                String token = authorizationHeader.substring(7).trim();

                // Prevent "Bearer null" / "Bearer undefined" / empty token
                if (token.isEmpty()
                        || "null".equalsIgnoreCase(token)
                        || "undefined".equalsIgnoreCase(token)) {

                    logger.warn("Invalid Bearer token received.");

                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    filterChain.doFilter(request, response);
                    return;
                }

                // Check if token is blacklisted
                if (tokenBlacklistService.isBlacklisted(token)) {
                    logger.info("Token is blacklisted.");
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }

                // Extract username and validate token
                if (SecurityContextHolder.getContext().getAuthentication() == null) {

                    String principalType = jwtHelper.getClaimFromToken(
                            token,
                            claims -> claims.get("principalType", String.class)
                    );

                    if ("PATIENT".equals(principalType)) {
                        authenticatePatient(request, token);
                    } else {
                        String username = extractUsernameFromToken(token);

                        if (username != null) {
                            authenticateUser(request, token, username);
                        }
                    }
                }

            } else {
                logger.info("Invalid or missing Authorization header.");
            }

            filterChain.doFilter(request, response);

        } catch (ExpiredJwtException e) {
            logger.warn("JWT token expired");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        } catch (JwtException e) {
            logger.warn("Invalid JWT token");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        } catch (Exception e) {
            logger.error("Unexpected error in JWT filter", e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

//    private void handlePreflightRequest(HttpServletResponse response) {
//        response.setHeader("Access-Control-Allow-Origin", "*");
//        response.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
//        response.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
//        response.setStatus(HttpServletResponse.SC_OK);
//    }

    private void handlePreflightRequest(HttpServletResponse response) {
        response.setHeader("Access-Control-Allow-Origin", "*");
        response.setHeader("Access-Control-Allow-Methods",
                "GET, POST, PUT, DELETE, OPTIONS");
        response.setHeader("Access-Control-Allow-Headers",
                "*");
        response.setStatus(HttpServletResponse.SC_OK);
    }

    private String extractUsernameFromToken(String token) {
        try {
            return jwtHelper.getUsernameFromToken(token);
        } catch (IllegalArgumentException e) {
            logger.error("Illegal argument while fetching username from token.", e);
        } catch (ExpiredJwtException e) {
            logger.warn("JWT token is expired.", e);
        } catch (MalformedJwtException e) {
            logger.error("Malformed JWT token.", e);
        } catch (Exception e) {
            logger.error("Unexpected error while fetching username from token.", e);
        }
        return null;
    }

    private void authenticateUser(HttpServletRequest request, String token, String username) {
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);

        if (jwtHelper.validateToken(token, userDetails)) {
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            logger.info("User authenticated successfully: {}", username);
        } else {
            logger.warn("Token validation failed for user: {}", username);
        }
    }

    private void authenticatePatient(HttpServletRequest request, String token) {
        Long patientId = jwtHelper.getClaimFromToken(token,
                claims -> claims.get("patientId", Long.class));
        if (patientId == null) {
            logger.warn("Patient token does not contain patientId");
            return;
        }

        Patient patient = patientRepository.findById(patientId).orElse(null);
        if (patient == null) {
            logger.warn("Patient not found for patientId: {}", patientId);
            return;
        }

        PatientPrincipal patientPrincipal = new PatientPrincipal(patient);
        if (jwtHelper.validateToken(token, patientPrincipal)) {
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(patientPrincipal, null,
                            patientPrincipal.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            logger.info("Patient authenticated successfully: {}", patientId);
        }
    }


    /** ABDM callbacks carry ABDM's own RSA-signed token, not one of ours: do not parse it here. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals(request.getContextPath() + "/actuator/health/readiness")
                || pathMatcher.match("/api/v3/hip/**", path)
                || pathMatcher.match("/api/v3/hiu/**", path)
                || pathMatcher.match("/api/v3/link/**", path)      // <-- new: link callback
                || pathMatcher.match("/api/hiecm/**", path)
                || pathMatcher.match("/v3/hip/**", path)
                || pathMatcher.match("/api/v3/links/**", path)
                || pathMatcher.match("/api/v3/patients/sms/**",path)
                || pathMatcher.match("/api/v1/abdm/m2/link/sms-notify/**", path)
                || pathMatcher.match("/api/v3/consent/**", path);
    }
}
