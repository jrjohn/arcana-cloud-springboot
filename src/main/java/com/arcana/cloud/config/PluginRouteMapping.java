package com.arcana.cloud.config;

import com.arcana.cloud.plugin.extension.RestEndpointExtension;
import com.arcana.cloud.plugin.runtime.PluginEndpointRegistrar;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Publishes plugin endpoints under {@code /api/v1/ext/{pluginKey}}.
 *
 * <p>The prefix is added here, so a plugin cannot replace a core route or a route of another plugin, and its
 * endpoints stay behind the security filter chain, which needs a login for this path.</p>
 */
@Component
@ConditionalOnProperty(name = "arcana.plugin.enabled", havingValue = "true")
public class PluginRouteMapping extends RequestMappingHandlerMapping implements PluginEndpointRegistrar {

    static final String PREFIX = "/api/v1/ext/";

    private final Map<String, List<RequestMappingInfo>> routes = new ConcurrentHashMap<>();
    /** The authority each endpoint object asks for; empty means any signed-in user. */
    private final Map<Object, String> permissions = Collections.synchronizedMap(new IdentityHashMap<>());

    public PluginRouteMapping() {
        setOrder(1); // after the core routes
    }

    /** Core controllers belong to the default mapping; this one only knows what plugins register. */
    @Override
    protected boolean isHandler(Class<?> beanType) {
        return false;
    }

    @Override
    protected void extendInterceptors(List<Object> interceptors) {
        interceptors.add(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (handler instanceof HandlerMethod method) {
                    requirePermission(method.getBean());
                }
                return true;
            }
        });
    }

    private void requirePermission(Object endpoint) {
        String permission = permissions.get(endpoint);
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        boolean allowed = permission != null && user != null && (permission.isEmpty()
            || user.getAuthorities().stream().anyMatch(authority ->
                permission.equals(authority.getAuthority()) || ("ROLE_" + permission).equals(authority.getAuthority())));
        if (!allowed) {
            throw new AccessDeniedException("The plugin endpoint needs another permission");
        }
    }

    @Override
    public void register(String pluginKey, Object endpoint) {
        Class<?> type = endpoint.getClass();
        RestEndpointExtension extension = AnnotationUtils.findAnnotation(type, RestEndpointExtension.class);
        if (extension == null) {
            throw new IllegalArgumentException(type.getName() + " has no @RestEndpointExtension");
        }
        Map<Method, RequestMappingInfo> mappings = MethodIntrospector.selectMethods(type,
            (MethodIntrospector.MetadataLookup<RequestMappingInfo>) method -> getMappingForMethod(method, type));
        if (mappings.isEmpty()) {
            throw new IllegalArgumentException(type.getName() + " has no request mapping");
        }
        RequestMappingInfo prefix = RequestMappingInfo.paths(PREFIX + pluginKey + "/" + extension.path())
            .options(getBuilderConfiguration()).build();
        mappings.forEach((method, mapping) -> {
            RequestMappingInfo route = prefix.combine(mapping);
            registerMapping(route, endpoint, method);
            routes.merge(pluginKey, List.of(route),
                (known, added) -> Stream.concat(known.stream(), added.stream()).toList());
        });
        permissions.put(endpoint, extension.requiresPermission()); // calls are refused until this is known
    }

    @Override
    public void unregister(String pluginKey) {
        List<RequestMappingInfo> registered = routes.remove(pluginKey);
        if (registered != null) {
            registered.forEach(route -> {
                HandlerMethod handler = getHandlerMethods().get(route);
                unregisterMapping(route);
                if (handler != null) {
                    permissions.remove(handler.getBean());
                }
            });
        }
    }
}
