# 枪弹天使：掠空落锤与九段处决｜动画候审包

> 仅为动作候审素材，不会自动接入战斗逻辑；**请勿在审批前合并 / 部署**。
> Forge 与 NeoForge 双资源树均附同名 `angel_finishers.preview.animation.json`。

## 动作清单
- `angel_mace_skyfall_v2` — 掠空落锤·重制，4.10 秒；10 个关键姿势。
- `angel_execute_p1` — 第一阶段·裂穹誓枪，8.15 秒；11 个关键姿势。
- `angel_execute_p2` — 第二阶段·激流断界，7.50 秒；10 个关键姿势。
- `angel_execute_p3` — 第三阶段·坠星断罪，8.25 秒；11 个关键姿势。
- `angel_execute_p4` — 第四阶段·启翼圣裁，8.90 秒；10 个关键姿势。
- `angel_execute_p5` — 第五阶段·破云贯心，9.15 秒；11 个关键姿势。
- `angel_execute_p6` — 第六阶段·铅雨终曲，8.10 秒；11 个关键姿势。
- `angel_execute_p7` — 第七阶段·禁咒绝响，9.25 秒；11 个关键姿势。
- `angel_execute_p8` — 第八阶段·百器葬列，9.60 秒；11 个关键姿势。
- `angel_execute_p9` — 第九阶段·万象归一，12.70 秒；15 个关键姿势。

## 基于实际代码的阶段映射
1. SPEAR：长矛 / 兼容缺失则剑。
2. RIPTIDE：激流三叉戟。
3. MACE：重锤，实际起跳由 `MaidMaceSmashBehavior.tryStartLeap` 驱动。
4. WINGS：初次展翼，主手仍按重锤配置。
5. LANCE：空中长矛突进。
6. GUN：加特林 / 多重弩替代。
7. SPELL：枪械与施法 / 切磋时可能切到弓。
8. TRINKET：浮游炮与饰品齐开，主手枪。
9. ALL：终局多体系叠加。

## 后续接入必要事项（本分支尚未动）
- 服务端必须创建真实的处决事件序号、阶段快照与起止时间戳，按目标合法性、距离与打断条件管理；**不能把敌人受到反作弊判定直接等同于处决播放的开始**。
- 客户端应有一次性专用主动作与严格最高优先级，短暂让位 use/swing/hold/cast 与硬编码四肢覆盖，避免重锤手臂错位。不能重复启动或每 tick 重新开始。
- `angel_mace_skyfall_v2` 需要与实际起跳/顶点/落点同步，不能照完整 4.1 秒强行拖住实体；可根据物理事件分段映射关键帧。
- 演出中锁定局部战斗动作、目标、实际伤害结算时机，允许服务器救援/传送/掉线打断，给予超时兜底并同步清空客户端动画状态。
- 先经离线姿态核查与实机碰撞/多视角验证，审核后再把 clip 并入现有 `bullet_angel.animation.json`，接入 `AngelAnimatable` 与同步协议。
- 当前 JSON 含正确的模型骨名，骨骼角度经过数值范围控制，但**尚未进行真正的 Blockbench 模型渲染或实机测试**。

## 导入方法
在 Blockbench 用同一 `bullet_angel.geo.json` 模型，导入本文件的 `animations` 动作，检查 `RightArm → RightForeArm → RightHand` 与左臂同名链；在 `swing:axe`、`hold_mainhand:axe` 不运行的前提下独立审阅。在线索不明确前，不要把 clip 本身作为作弊判断或玩家击杀机制。