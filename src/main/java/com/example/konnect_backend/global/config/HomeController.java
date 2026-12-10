package com.example.konnect_backend.global.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    @GetMapping("/")
    public String redirectToSwagger() {
        return "redirect:/swagger-ui/index.html";
    }

    @GetMapping("/privacy")
    public String privacy() {
        return "forward:/privacy.html";
    }

    @GetMapping("/terms")
    public String terms() {
        return "forward:/terms.html";
    }

    @GetMapping("/support")
    public String support() {
        return "forward:/support.html";
    }

    @GetMapping("/account-deletion")
    public String accountDeletion() {
        return "forward:/account-deletion.html";
    }

}