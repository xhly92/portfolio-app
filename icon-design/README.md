# 组合罗盘 · 应用图标与命名方案

> 对应工程：`D:\Project\Test1`（跨市场投资组合管理 App，A 股 + 美股，`com.pfapp.portfolio`）
> 当前应用名是「我的组合」，AndroidManifest 里还没有配置 `android:icon`，本目录提供可直接使用的整套启动图标。

## 一、命名建议（4 字以内）

| 排序 | 名称 | 说明 |
|---|---|---|
| 主推 | **组合罗盘** | 4 字。组合 = 多组合/持仓聚合；罗盘 = 资产配置、健康分与方向感，和图标环形配置图 + 指向右上的指针一致。比「我的组合」更有产品感和记忆点，不土也不油腻。 |
| 备选 | 跨市组合 | 4 字，最直白点出 A 股 + 美股跨市场；略像功能名，品牌感弱一点。 |
| 备选 | 组合看板 | 4 字，工具感强，适合强调总资产/盈亏/分布看板。 |
| 备选 | 我的组合 | 沿用现名（4 字），稳但普通，和别人的组合类 App 容易撞名。 |

配套 Slogan：**A股 · 美股，一屏掌握**（副标题可继续用「跨市场投资组合管理」）。
英文名可用 **Portfolio Compass**。

## 二、图标设计说明

- **P 形主体**：P = Portfolio，同时是一枚向上生长的箭头，表达组合净值与收益曲线向上。
- **环形资产配置图**：P 的圆环由四段组成（白、亮蓝、天蓝、琥珀金），对应「资产分布」环形图与多市场、多资产类别；琥珀金取自主题色里的 `glowAmber #F59E0B`，用来区分债券/防御资产那一类。
- **配色**：深海军蓝 `#0B1020 → #12182D` 渐变底 + 蓝色辉光边缘，直接取自总资产 Hero 卡 `#12182D → #1B2639` 与品牌蓝 `#2563EB / #60A5FA`；白蓝渐变的 3D 玻璃质感对应 v1.19 起「纯白浅色 + 边缘玻璃」的界面语言。
- **小尺寸**：主体居中约占 64%，粗壮圆润的 P 形在 48px、36px 下仍能一眼认出；已按 Android 自适应图标规范把前景缩进安全区，圆形 / 方圆形 / 圆角方形遮罩都不会裁到箭头。

## 三、文件清单

```
icon-design/
├── 组合罗盘-图标-1024.png          # 1024×1024 全出血主图（商店 / 原始主图）
├── 组合罗盘-图标-圆角1024.png       # 圆角透明底，适合展示 / 分享
├── 组合罗盘-图标-预览.png           # 命名 + 多尺寸桌面预览
├── android-res/                    # 可直接合并进 android/app/src/main/res/
│   ├── mipmap-mdpi ~ xxxhdpi/      # 48 / 72 / 96 / 144 / 192 px（方形 + 圆形）
│   ├── mipmap-anydpi-v26/          # adaptive-icon XML（ic_launcher / ic_launcher_round）
│   ├── drawable-nodpi/             # 108dp 自适应前景（432px，已留安全区）+ 背景
│   └── values/                     # ic_launcher_background 颜色
├── candidates/                     # 过程稿（A 3D 罗盘 / B P 形标志 / C 玻璃卡片）
├── build_icon_assets.py            # 可复现的生成脚本
└── README.md
```

## 四、接入 Android 工程

1. 拷贝资源（覆盖同名启动图标文件夹即可）：

```powershell
Copy-Item -Recurse -Force 'D:\Project\Test1\icon-design\android-res\*' `
  'D:\Project\Test1\android\app\src\main\res\'
```

2. 在 `android/app/src/main/AndroidManifest.xml` 的 `<application>` 里补上图标属性（目前没有配置 icon）：

```xml
<application
    android:name=".PortfolioApp"
    android:icon="@mipmap/ic_launcher"
    android:roundIcon="@mipmap/ic_launcher_round"
    ... >
```

3. 如需改名，把 `app/src/main/res/values/strings.xml` 的 `app_name` 改为「组合罗盘」；包名 `com.pfapp.portfolio` 不用动：

```xml
<string name="app_name">组合罗盘</string>
```

4. 重新执行 `:app:assembleDebug` 即可在桌面看到新图标。