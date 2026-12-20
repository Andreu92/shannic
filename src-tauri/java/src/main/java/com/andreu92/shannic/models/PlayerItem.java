package com.andreu92.shannic.models;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.io.Serializable;

public class PlayerItem implements Serializable {
    @JsonProperty("id")
    public String id;
    @JsonProperty("title")
    public String title;
    @JsonProperty("author")
    public String author;
    @JsonProperty("thumbnail")
    public String thumbnail;
    @JsonProperty("src")
    public String src;
}
