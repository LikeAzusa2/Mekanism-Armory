# Mekanism: Armory

作者：LikeAzusa2

面向 Minecraft 1.21.1 / NeoForge 的 Mekanism 战斗与终局工业附属。

## 主要内容

- 模块化近战武器、Meka-AR01 复合枪、Meka-SR01 电磁重狙与 Meka-SP01 巡星智慧手枪。
- 专用弹药、精密加工机与弹药装配生产线。
- 反物质与暗物质多方块设施。
- Meka-Ω 宙冕动力装甲及配套单元。
- Mekanism 原生模块、能量、化学品、头盔 HUD 与可选 JEI 集成，提供中英文文本。

## Meka-SP01 巡星

在工作台合成巡星并充电。用弹药装配机制作一只 SP01 星匣和 12 枚 P01 星迹脉冲弹。主手持有巡星时，短按装填键（默认 R）补弹，长按打开备用匣轮盘，松开确认。主手默认自动锁定至多 3 个可见目标，装上广域扫描后可调至 6 个。全息面板随目标数量自动分格。单击攻击键依次释放，发射后保留有效锁定。快速标记、广域扫描和脉冲增幅三个专属单元可在原生模块调节器里分别设置。

## 环境与构建

需要 Java 21、Minecraft 1.21.1、NeoForge 21.1.268，以及 Mekanism 和 Mekanism: Generators 10.7.19.85。JEI 为可选客户端依赖。

Windows：

    .\gradlew.bat build

Linux / macOS / Git Bash：

    ./gradlew build

构建产物位于 build/libs/，首次构建需要联网下载依赖。

## 许可证

MIT License，详见 LICENSE。第三方组件的许可声明保留在相应资源中。
