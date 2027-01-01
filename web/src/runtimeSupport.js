// Configuration keys retained for compatibility whose values are not consumed by a shipped action.
// Keep them editable and distinguish their status from active settings and local-only metadata.
export const storedOnlyKeys = new Set([
  'tactics_mode',
  'collect_clan_castle',
  'lighting_on_air_sweeper',
  'lighting_on_air_defence',
  'lighting_on_mortar',
  'lighting_on_wizard_tower',
  'ai_deploy_troops',
  'change_heroes',
  'building_conversion_settings',
  'upgrade_after_fail_wall_upgrade',
  'stop_battle_when_no_star',
  'play_ladder',
  'change_base',
  'helper_settings',
  'upgrade_research_helper',
  'upgrade_builder_apprentice',
  'do_clan_games',
  'claim_clan_game_rewards',
  'play_clan_war',
  'start_clan_war_settings',
  'buy_star_ore_with_raid_medal',
  'buy_clock_tower_potion_with_raid_medal',
  'buy_ring_of_wall_with_raid_medal',
  'buy_research_potion_with_raid_medal',
  'buy_training_potion_with_raid_medal',
  'buy_star_ore_with_event_medal',
  'buy_builder_potion_with_event_medal',
  'buy_new_equipment_with_event_medal',
  'buy_research_potion_with_event_medal',
  'use_research_potion',
  'sell_training_potion',
  'use_clock_tower_potion',
  'sell_clock_tower_potion',
  'use_builder_potion',
  'sell_ring_of_wall',
  'claim_timed_rewards',
  'claim_token_rewards',
  'claim_free_shop_rewards',
  'use_temp_items',
  'create_consecutive_clans',
  'invite_players',
  'clan_name',
  'consecutive_count',
  'switch_account_after_battles_with_tasks',
  'gem_count',
  'data_content',
]);

const explanations = {
  record_progress: '开启后会记住下一个账号。关闭时从首个可用账号开始，保留以前的记录。',
  runtime_screenshot: '开启后，连续五次未识别到村庄界面时在应用私有目录保存一张诊断截图，最多轮换保留六张。截图可能包含游戏信息。',
  auto_start: '设备开机启动时有 60 秒倒计时。手动打开设置时不会开始倒计时。',
  research_setting: '国服新版侧栏会核对名称、价格和等级，选择当前可见的候选项。升级需手动确认。',
  builder_base_research: '国服新版侧栏会核对名称和价格，选择当前可见的候选项。升级需手动确认。',
  minion_prince: '未确认英雄位置，当前版本跳过该英雄的建筑升级。',
  gem_count: '该数量不限制宝石消耗。请谨慎启用创号时的宝石秒建筑功能。',
  data_content: '当前客户端只保存此字段，不能使用该内容登录。请勿填入敏感信息。',
  play_ladder: '仅用于兼容旧配置。当前排位功能由“排位对战”开关控制。',
  upgrade_equipments_strict_priority: '仅按英雄升级时使用。当前英雄最高优先级的装备无法升级时停止，不跳到后面的装备。',
};

export function runtimeBadge(key) {
  if (storedOnlyKeys.has(key)) return '仅保存';
  if (key === 'research_setting' || key === 'builder_base_research') return '侧栏需确认';
  if (key === 'minion_prince') return '暂跳过';
  return '';
}

export function runtimeHelp(setting) {
  if (storedOnlyKeys.has(setting.key)) {
    return explanations[setting.key] || '可以保存和同步此项。当前版本尚未接入对应游戏操作，开启后不会自动执行。';
  }
  return [explanations[setting.key], setting.help].filter(Boolean).join(' ');
}
