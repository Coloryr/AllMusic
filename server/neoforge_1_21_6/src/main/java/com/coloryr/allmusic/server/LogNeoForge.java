package com.coloryr.allmusic.server;

import com.coloryr.allmusic.server.core.side.IAllMusicLogger;
import net.kyori.adventure.text.Component;

public class LogNeoForge implements IAllMusicLogger {
    @Override
    public void data(Component data) {
        if (AllMusicServer.audiences != null) {
            AllMusicServer.audiences.console().sendMessage(data);
        }
    }
}
