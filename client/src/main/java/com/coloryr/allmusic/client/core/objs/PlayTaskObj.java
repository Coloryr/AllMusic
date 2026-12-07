package com.coloryr.allmusic.client.core.objs;

import java.util.Map;

public class PlayTaskObj {
    public String primaryUrl;
    public String url;
    public int time;
    public Map<String, String> headers;
    public Map<String, Map<String, String>> backupHeaders;
}
