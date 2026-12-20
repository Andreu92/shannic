package com.andreu92.shannic.models;
public class SearchItem {
    public SearchItem(String id, String title, String author, String thumbnail, long duration) {
      this.id = id;
      this.title = title;
      this.author = author;
      this.thumbnail = thumbnail;
      this.duration = duration;
    }
  
    public String id;
    public String title;
    public String author;
    public String thumbnail;
    public long duration;
}