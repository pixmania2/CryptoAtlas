package io.cryptoatlas.server;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The web app draws its own pages, so each of its addresses gets the same start page. */
@Controller
class WebApp {

    @GetMapping({"/", "/applications/**", "/map", "/fixes/**", "/inventory/**", "/coverage/**", "/activity", "/team"})
    String page() {
        return "forward:/index.html";
    }
}
