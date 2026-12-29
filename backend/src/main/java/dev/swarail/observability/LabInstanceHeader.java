package dev.swarail.observability;

import java.io.IOException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Opt-in only, to prove traffic reaches multiple replicas in an isolated lab. */
@Component
@ConditionalOnProperty(name="swarail.lab.instance-header",havingValue="true")
public class LabInstanceHeader extends OncePerRequestFilter {
    private final String name = System.getenv().getOrDefault("HOSTNAME","local");

    @Override
    protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-SwaRail-Lab-Instance",name);
        chain.doFilter(request,response);
    }
}
