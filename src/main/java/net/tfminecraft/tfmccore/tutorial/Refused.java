package net.tfminecraft.tfmccore.tutorial;

import java.io.IOException;

/** The daily reset may not run. Nothing was changed; the message says why. */
final class Refused extends IOException {
    private static final long serialVersionUID = 1L;

    Refused(String why) {
        super(why);
    }
}
