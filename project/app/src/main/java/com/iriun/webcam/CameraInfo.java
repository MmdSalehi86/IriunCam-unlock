package com.iriun.webcam;

import java.io.Serializable;

public final class CameraInfo implements Serializable {

    public final String id;
    public final String facing;
    public final String name;

    public CameraInfo(String id, String facing, String name) {
        this.id = id;
        this.facing = facing;
        this.name = name;
    }

    @Override
    public String toString() {
        return id + "," + facing + "," + name;
    }
}
