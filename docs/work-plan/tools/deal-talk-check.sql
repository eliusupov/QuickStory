-- Bot deal talk live check (BOT-DEAL-TALK-ARCH.md T5). Every block should return no rows.
-- Run: mysql -uroot -proot cosmic -e "set @p=8023, @since=UNIX_TIMESTAMP(NOW() - INTERVAL 3 HOUR)*1000; source docs/work-plan/tools/deal-talk-check.sql"

-- 1. Two bot lines to the player inside 1 s (two voices).
select 'two lines in 1s' chk, a.char_id bot, a.id, a.txt, b.id id2, b.txt txt2
from bot_talk a join bot_talk b on b.char_id = a.char_id and b.partner = a.partner and b.id > a.id and b.at - a.at <= 1000
where a.partner = @p and a.kind = 'SAY' and b.kind = 'SAY' and a.at >= @since;

-- 2. A bot's number that moved back after moving toward him (up then down, or down then up), same item talk.
with n as (
  select id, at, char_id, txt,
         cast(regexp_substr(lower(txt), '[0-9]+(\\.[0-9]+)?(?=\\s?[km]\\b)|[0-9]{4,}') as decimal(14,2))
           * case when regexp_like(lower(txt), '[0-9](\\.[0-9]+)?\\s?m\\b') then 1000000
                  when regexp_like(lower(txt), '[0-9](\\.[0-9]+)?\\s?k\\b') then 1000 else 1 end v
  from bot_talk where partner = @p and kind = 'SAY' and chan in ('shop', 'whisper', 'trade') and at >= @since
), s as (
  select n.*, lag(v) over w p1, lag(v, 2) over w p2 from n where v > 0 window w as (partition by char_id order by id)
)
select 'number moved back' chk, char_id bot, id, p2, p1, v, txt from s
where p2 is not null and sign(p1 - p2) <> 0 and sign(v - p1) = -sign(p1 - p2);

-- 3. He said "come buy", or ok/deal to a bot's number, and in 5 min the bot neither traded, came to his shop, nor came to the window.
select 'no follow-through' chk, h.partner bot, h.id, h.txt from bot_talk h
where h.char_id = @p and h.kind = 'SAY' and h.at >= @since and h.at < UNIX_TIMESTAMP() * 1000 - 300000
  and (regexp_like(lower(h.txt), 'come (and |n )?(buy|get)|buy (it )?(from|at|in) my')
       or regexp_like(lower(h.txt), '^(ok|okay|k|deal|sure|fine)\\b')
          and regexp_like((select t.txt from bot_talk t where t.char_id = h.partner and t.partner = @p and t.kind = 'SAY' and t.id < h.id order by t.id desc limit 1), '[0-9]'))
  and not exists (select 1 from bot_talk x where x.char_id = h.partner and x.partner = @p and x.at > h.at and x.at <= h.at + 300000
                  and x.kind in ('TRADE_DONE', 'SHOP_BUY', 'TRADE_INVITE', 'SHOP_VISIT', 'TRADE_ANSWER'));

-- 4. An unprompted whisper: not a buddy, and he wrote nothing to that bot in the 15 min before.
select 'unprompted whisper' chk, w.char_id bot, w.id, w.txt from bot_talk w
where w.partner = @p and w.kind = 'SAY' and w.chan = 'whisper' and w.at >= @since
  and not exists (select 1 from buddies b where b.characterid = @p and b.buddyid = w.char_id)
  and not exists (select 1 from bot_talk h where h.char_id = @p and h.partner = w.char_id and h.at between w.at - 900000 and w.at);
