# SkyProfile

Hypixel SkyBlock 玩家查看器（Fabric · Minecraft 26.3，只装客户端）。

- `/pvf <IGN>` 查看玩家；不写名字就看自己。界面右上角可以直接查别人，点存档名切换存档
- `/pvfkey <key>` 设置 Hypixel API key（在 developer.hypixel.net 申请；存在 `config/skyprofile.json`，只发给 api.hypixel.net）
- `/pvflang cn|en` 切换语言

估价规则移植自 [SkyHelper-Networth](https://github.com/Altpapier/SkyHelper-Networth)（MIT, Copyright (c) 2022 Altpapier）。
宠物头像来自 NotEnoughUpdates-REPO。

开发自测：设置环境变量 `SKYPROFILE_FIXTURE=<文件夹>`（里面放 uuid.json、profiles.json、museum.json）后运行 `runClient` 并进入世界。
