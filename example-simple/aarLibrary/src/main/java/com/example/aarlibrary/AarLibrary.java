package com.example.aarlibrary;

import com.example.androidlib1.AndroidLib1;
import com.example.androidlib2.AndroidLib2;

/**
 * Main entry point for the fat AAR library.
 * This class uses both androidLib1 and androidLib2 which are embedded.
 */
public class AarLibrary {

    public String getMessage() {
        return AndroidLib1.greet() + " | " + AndroidLib2.greet();
    }
}

