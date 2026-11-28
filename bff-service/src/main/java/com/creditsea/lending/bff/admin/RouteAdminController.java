package com.creditsea.lending.bff.admin;

import com.creditsea.lending.bff.admin.RouteAdminDtos.CacheView;
import com.creditsea.lending.bff.admin.RouteAdminDtos.CreateRouteRequest;
import com.creditsea.lending.bff.admin.RouteAdminDtos.RouteView;
import com.creditsea.lending.bff.admin.RouteAdminDtos.UpdateRouteRequest;
import com.creditsea.lending.commons.security.InternalApi;
import com.creditsea.lending.commons.security.ServiceAuthentication;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Route administration. Internal only (service token required) and restricted to an operator
 * console; in the dev profile the Postman "evaluator" client may use it too.
 */
@RestController
@RequestMapping("/internal/admin/routes")
@InternalApi(callers = "admin-console")
public class RouteAdminController {

    private final RouteAdminService admin;

    public RouteAdminController(RouteAdminService admin) {
        this.admin = admin;
    }

    @GetMapping
    public List<RouteView> list() {
        return admin.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RouteView create(@Valid @RequestBody CreateRouteRequest request, Authentication caller) {
        return admin.create(request, actor(caller));
    }

    @PatchMapping("/{routeKey}")
    public RouteView update(@PathVariable String routeKey, @Valid @RequestBody UpdateRouteRequest request,
                            Authentication caller) {
        return admin.update(routeKey, request, actor(caller));
    }

    @DeleteMapping("/{routeKey}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String routeKey, Authentication caller) {
        admin.delete(routeKey, actor(caller));
    }

    /** Reloads routes from the database on every instance now (instead of waiting for change detection). */
    @PostMapping("/cache/refresh")
    public CacheView refresh(Authentication caller) {
        return admin.refresh(actor(caller));
    }

    @GetMapping("/cache")
    public CacheView cache() {
        return admin.cache();
    }

    private static String actor(Authentication caller) {
        return "service:" + ((ServiceAuthentication) caller).caller();
    }
}
