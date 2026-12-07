package com.coloryr.allmusic.server.core.command.sub;

import com.coloryr.allmusic.server.core.AllMusic;
import com.coloryr.allmusic.server.core.IMusicApi;
import com.coloryr.allmusic.server.core.command.ACommand;
import com.coloryr.allmusic.server.core.music.PlayRuntime;
import com.coloryr.allmusic.server.core.objs.music.SongInfoObj;

import java.util.List;
import java.util.Map;

public class CommandTest extends ACommand {
    @Override
    public void execute(Object sender, String name, String[] args) {
        if (args.length < 2) {
            AllMusic.side.sendMessage(sender, AllMusic.getMessage().command.error);
            return;
        }

        String musicID = null;
        IMusicApi api = null;

        if (args.length == 2) {
            api = AllMusic.MUSIC_APIS.get(AllMusic.getConfig().defaultApi);
            musicID = args[1];
        } else if (args.length == 3) {
            api = AllMusic.MUSIC_APIS.get(args[1]);
            musicID = args[2];
        } else {
            AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>错误的指令");
        }

        if (api == null) {
            AllMusic.side.sendMessage(sender, AllMusic.getMessage().musicPlay.error2);
            return;
        }

        if (api.checkId(musicID)) {
            AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>正在测试解析" + musicID);
            try {
                SongInfoObj info = api.getMusic(musicID, "test", false);
                if (info == null) {
                    AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>测试解析失败");
                    return;
                }
                AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>音乐名称 " + info.getName());
                AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>音乐作者 " + info.getAuthor());
                String url = api.getPlayUrl(musicID);
                AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>播放地址 " + url);
                Map<String, String> headers = PlayRuntime.resolvePlayHeaders(api, musicID, url);
                if (!headers.isEmpty()) {
                    AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>附加请求头 "
                            + String.join(", ", headers.keySet()));
                }
                List<String> backups = api.getPlayBackupUrls(musicID);
                if (backups != null && !backups.isEmpty()) {
                    AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>备用地址数 "
                            + backups.size());
                }
            } catch (Exception e) {
                AllMusic.side.sendMessage(sender, "<light_purple>[AllMusic]<dark_green>测试解析错误");
                e.printStackTrace();
            }
        }
    }
}

