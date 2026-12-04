# EndVoidRescue 插件原理图

```mermaid
flowchart TD
    subgraph 死亡阶段["死亡阶段 (PlayerDeathEvent, HIGHEST, ignoreCancelled=true)"]
        A["PlayerDeathEvent"] --> B{"player.getWorld().getEnvironment() 等于配置环境<br/>且 lastDamageCause 非 null 且 cause 等于配置死因?"}
        B -- 否 --> Z["不做处理"]
        B -- 是 --> C["keepInventory=true<br/>getDrops().clear()"]
        C --> D["pending = store.get(playerId)<br/>读取已有待返还物品"]
        D --> E{"还有待处理的背包槽位?"}
        E -- 是 --> F0{"当前槽位为空或空气?"}
        E -- 否 --> N{"pending 是否为空?"}
        F0 -- 是 --> E
        F0 -- 否 --> F{"当前物品在黑名单?"}
        F -- 是 --> X["processItem 返回 null<br/>清空原槽位"]
        F -- 否 --> G{"Tag.SHULKER_BOXES 命中?"}
        G -- 是 --> H["处理盒内内容并追加到 pending<br/>processItem 返回 null"]
        G -- 否 --> I{"Tag.ITEMS_BUNDLES 命中?"}
        I -- 是 --> J["processBundle 递归处理内容<br/>返回收纳袋"]
        I -- 否 --> K{"祛魔已启用且物品带 MENDING?"}
        K -- 是 --> L["移除所有非诅咒附魔<br/>恢复 REPAIR_COST 默认值"]
        K -- 否 --> M["保留原物品"]
        L --> P{"ENCHANTED_BOOK 且处理后<br/>无存储附魔?"}
        P -- 是 --> Q["转换为普通书"]
        P -- 否 --> R["保留处理后的物品"]
        Q --> R
        H --> U["返回值写回当前槽位"]
        J --> U
        X --> U
        M --> U
        R --> U
        U --> E
        N -- 是 --> S["store.remove(playerId)"]
        N -- 否 --> T["mergeIfConfigured(pending)<br/>store.put(playerId, ...)"]
    end

    subgraph 重生阶段["重生阶段 (PlayerRespawnEvent；未显式指定优先级)"]
        V["PlayerRespawnEvent<br/>pending = store.get(playerId)"] --> W{"pending 是否为空?"}
        W -- 是 --> X2["store.remove(playerId)<br/>return"]
        W -- 否 --> Y["读取 event.getRespawnLocation()"]
        Y --> Y2["同步调用 burst(...)"]
        Y2 --> AA["burst 正常返回后<br/>store.remove(playerId)"]
        Y2 -. 抛出异常 .-> AB["异常未由处理器捕获<br/>store.remove 不执行，记录仍在内存数据中"]
    end
```

`save-mode` 为 `immediate` 时，`store.put/remove` 在数据变更后立即写入 `pending-drops.yml`；为 `shutdown` 时变更延迟到插件关闭时写入，且 `onDisable` 在所有模式下都会调用 `store.save()`。启动时读取文件，缺少的配置键会补入默认值。`burst.radius` 在配置初始化时校验为 `[0, 0.5]`，超出范围或不是有限数值时恢复默认值并记录 warning；`burst()` 将负 `pickup-delay-ticks` 按 0 处理。写盘失败会记录 `SEVERE`；内存中的当前数据保留，未成功写入的变更无法保证在重启后保留。

## 潜影盒处理原理图

```mermaid
flowchart TD
    A["背包槽位中的潜影盒 ItemStack"] --> B{"Tag.SHULKER_BOXES<br/>是否标记此类型?"}
    B -- 否 --> Z["返回主流程继续处理"]
    B -- 是 --> C["从 BlockStateMeta 读取 ShulkerBox<br/>遍历 getInventory().getContents()"]
    C --> D{"还有未处理的槽位?"}
    D -- 否 --> R["processItem 返回 null<br/>潜影盒本身不保留"]
    D -- 是 --> E{"当前内容为 null 或空气?"}
    E -- 是 --> F["跳过"]
    E -- 否 --> G{"黑名单物品?"}
    G -- 是 --> F
    G -- 否 --> H["clone 克隆副本"]
    H --> I{"副本为 BundleMeta?"}
    I -- 是 --> J["processBundle(..., 0)<br/>达到深度上限时该层原样返回"]
    I -- 否 --> K{"祛魔已启用且带 MENDING?"}
    K -- 否 --> M["保留原内容"]
    K -- 是 --> L["移除非诅咒附魔<br/>恢复 REPAIR_COST 默认值"]
    L --> N{"ENCHANTED_BOOK 且处理后<br/>无存储附魔?"}
    N -- 是 --> O["转换为普通书"]
    N -- 否 --> P["保留处理后的物品"]
    O --> Q["加入 pending"]
    P --> Q
    J --> Q
    M --> Q
    F --> D
    Q --> D
```

## 收纳袋处理说明

- 背包中的收纳袋保留在原槽位，仅重写其内部物品列表。
- 黑名单物品从收纳袋内容中移除；祛魔启用时，带经验修补的物品执行砂轮式祛魔。
- `processBundle` 从 `depth=0` 开始；达到 `depth >= 16` 时该收纳袋原样返回，不再处理其内容。
- 潜影盒内容中出现收纳袋时，先递归净化收纳袋，再将整个收纳袋加入待返还列表。

## 物品散落物理效果流程图

```mermaid
flowchart TD
    A["burst() 开始<br/>读取已校验的 radius<br/>pickupDelay = max(0, pickup-delay-ticks)"] --> A2["水平原点对齐到方块中心<br/>blockX+0.5 / blockZ+0.5"]
    A2 --> B["区块未加载时调用<br/>world.getChunkAt(location)"]
    B --> C["遍历每个待爆出 ItemStack"]
    C --> D["生成随机角度<br/>θ ~ U(0, 2π)"]
    D --> E["均匀面积分布半径<br/>r = sqrt(u) * radius, u ∈ [0,1)"]
    E --> F["计算掉落坐标<br/>x = blockX+0.5 + cos(θ)·r<br/>y = y0 + 1<br/>z = blockZ+0.5 + sin(θ)·r"]
    F --> G["dropItem 生成 Item 实体"]
    G --> H["setPickupDelay(pickupDelay)"]
    H --> I["setVelocity<br/>vx = (u1-0.5)·0.08<br/>vy = 0<br/>vz = (u2-0.5)·0.08"]
    I --> J["受重力与阻力影响<br/>自然下落"]
    J --> K{"还有物品?"}
    K -- 是 --> C
    K -- 否 --> L["记录日志<br/>Released N item stack(s)"]
    L --> M["结束"]
```

### 符号含义

| 符号 | 含义 | 取值范围 / 说明 |
|------|------|----------------|
| $\theta$ | 随机角度 | $\theta = 2\pi \cdot \texttt{random.nextDouble()}$，取值范围 $[0, 2\pi)$，决定物品散落的水平方向 |
| $u, u_1, u_2$ | 均匀随机数 | 由 `random.nextDouble()` 生成，取值范围 $[0, 1)$ |
| $r$ | 散落半径 | $r = \sqrt{u} \cdot R$；当 $R>0$ 时 $0 \le r < R$，$R=0$ 时 $r=0$。使用平方根实现**均匀面积分布**，避免物品集中在圆心 |
| $R$ | 格内散落程度 | 来自 `burst.radius`，有效范围 $[0, 0.5]$；超出范围或不是有限数值时恢复默认值并记录 warning |
| $x_0, y_0, z_0$ | 重生点坐标 | 水平对齐到所在方块中心；Y 为脚底 |
| $x, y, z$ | 物品生成坐标 | $x = \mathrm{blockX}+0.5 + \cos(\theta) \cdot r$<br>$y = y_0 + 1$<br>$z = \mathrm{blockZ}+0.5 + \sin(\theta) \cdot r$ |
| $v_x, v_y, v_z$ | 初速度分量 | $v_x = (u_1 - 0.5) \cdot 0.08$，$v_x \in [-0.04, 0.04)$<br>$v_y = 0$<br>$v_z = (u_2 - 0.5) \cdot 0.08$，$v_z \in [-0.04, 0.04)$ |
| $N$ | ItemStack 数量 | 本次爆出的 `ItemStack` 数量 |
