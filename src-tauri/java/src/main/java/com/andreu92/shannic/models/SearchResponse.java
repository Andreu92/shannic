package com.andreu92.shannic.models;

import java.util.List;

public class SearchResponse {
    public SearchResponse(boolean hasNextPage, List<SearchItem> items) {
      this.hasNextPage = hasNextPage;
      this.items = items;
    }
    public boolean hasNextPage;
    public List<SearchItem> items;
}
