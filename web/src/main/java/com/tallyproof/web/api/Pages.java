package com.tallyproof.web.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class Pages {
    /** proof pages: the token stays in the address and proof.html reads it */
    @GetMapping("/p/{token}")
    public String proof() { return "forward:/proof.html"; }
}
