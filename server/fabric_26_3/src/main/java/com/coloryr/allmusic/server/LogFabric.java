package com.coloryr.allmusic.server;

import com.coloryr.allmusic.server.core.side.IAllMusicLogger;
import net.kyori.adventure.text.Component;


public class LogFabric implements IAllMusicLogger {
    @Override
    public void data(Component data) {
        if (AllMusicServer.server != null) {
            AllMusicServer.server.sendMessage(data);
        }
    }
}
