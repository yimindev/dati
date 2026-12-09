package com.dati.auth.oidc;

import com.dati.auth.server.pojo.LoginResponse;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/public/auth/oidc")
public class OidcLoginController {

    private final OidcClients clients;
    private final OidcLoginSession login;

    OidcLoginController(OidcClients clients, OidcLoginSession login) {
        this.clients = clients;
        this.login = login;
    }

    @GetMapping("/providers")
    public List<OidcClients.ProviderView> providers() {
        return clients.providers();
    }

    // The custom header prevents cross-origin form submissions from consuming the same-origin handoff.
    @PostMapping(value = "/exchange", headers = "X-DatI-OIDC=1")
    public ResponseEntity<LoginResponse> exchange(HttpServletRequest request) {
        if (!clients.enabled()) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LoginResponse(login.consume(request)));
    }
}
