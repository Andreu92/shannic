package com.andreu92.shannic.models;

import com.fasterxml.jackson.annotation.JsonProperty;

public class AudioItem extends PlayerItem {
  public AudioItem(
    String id,
    String title,
    String author,
    long duration,
    String thumbnail, 
    String src,
    long expiresAt
  ) {
    this.id = id;
    this.title = title;
    this.author = author;
    this.duration = duration;
    this.thumbnail = thumbnail;
    this.src = src;
    this.expiresAt = expiresAt;
  }
  
  @JsonProperty("duration")
  public long duration;
  
  @JsonProperty("expires_at")
  public long expiresAt;
}
