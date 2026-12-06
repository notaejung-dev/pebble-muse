// Pebble Time 2용 "Muse" 워치앱
// - 가운데 버튼: 시계 기본 음성 인식으로 말하기 → 폰 도우미(Muse 도우미 앱)가 Muse에게 전달
// - Muse의 답은 폰 도우미가 시계로 보내 줌 → 채팅처럼 쌓아서 보여 줌
// - 위·아래 버튼: 한 화면씩 스크롤, 왼쪽(뒤로) 버튼: 앱 종료
#include <pebble.h>

// ---- 크기·개수 ----
#define TOP_H 30          // 위쪽 막대 높이
#define MAX_MSGS 12       // 화면에 남겨 둘 대화 개수 (넘으면 오래된 것부터 지움)
#define MAX_TEXT 1500     // 한 메시지 최대 길이(바이트). 폰이 이보다 길면 잘라서 보냄
#define PAD 5             // 말풍선 안쪽 여백
#define GAP 6             // 말풍선 사이 간격
#define SIDE 4            // 화면 좌우 여백
#define INDENT 22         // 말풍선이 반대쪽으로 비워 두는 폭

// ---- 폰과 주고받는 약속 (폰 도우미 WatchBridge.kt 와 같아야 함) ----
// 시계→폰 CMD: 1=말 보내기(TEXT), 2=처음 인사(최근 대화 달라)
// 폰→시계 STATUS: 0=메시지 조각(FROMME, IDX, TOTAL, TEXT, HIST), 1=Muse에게 보냄,
//                 2=오류(ERRMSG), 3=안내(ERRMSG), 4=최근 대화 시작(기존 화면 비움)
enum { CMD_SEND = 1, CMD_HELLO = 2 };
enum { ST_CHUNK = 0, ST_SENT = 1, ST_ERROR = 2, ST_INFO = 3, ST_HIST_BEGIN = 4 };

typedef struct {
  char *text;   // 메시지 글 (malloc)
  bool me;      // true=내가 한 말, false=Muse
  int y, h, w;  // 화면 안 위치·크기 (relayout에서 계산)
} Msg;

static Msg s_msgs[MAX_MSGS];
static int s_count;

static Window *s_win;
static Layer *s_top;
static ScrollLayer *s_scroll;
static Layer *s_chat;
static BitmapLayer *s_big_layer;
static TextLayer *s_hint;
static GBitmap *s_icon, *s_big;
static GFont s_font;

static char s_status[80] = "";
static AppTimer *s_wait_timer, *s_hello_timer;
static DictationSession *s_dict;
static char s_rx[MAX_TEXT + 1];   // 여러 조각으로 온 메시지를 모으는 곳
static int s_rx_len;
static int s_hello_tries;
static int s_last_cmd;
static bool s_phone_ok;           // 폰 도우미에게서 한 번이라도 답을 받았는지
static AppTimer *s_phone_timer;

// ---------- 메시지 목록 ----------

// 메시지 하나 추가 (가득 차면 가장 오래된 것을 지움)
static void add_msg(const char *text, bool me) {
  if (s_count == MAX_MSGS) {
    free(s_msgs[0].text);
    memmove(&s_msgs[0], &s_msgs[1], sizeof(Msg) * (MAX_MSGS - 1));
    s_count--;
  }
  size_t n = strlen(text);
  if (n > MAX_TEXT) n = MAX_TEXT;
  char *p = malloc(n + 1);
  if (!p) return;
  memcpy(p, text, n);
  p[n] = '\0';
  s_msgs[s_count] = (Msg){ .text = p, .me = me };
  s_count++;
}

static void clear_msgs(void) {
  for (int i = 0; i < s_count; i++) free(s_msgs[i].text);
  s_count = 0;
}

// ---------- 화면 배치 ----------

// 말풍선 크기·위치를 다시 계산하고 스크롤 범위를 맞춤
static void relayout(void) {
  GRect b = layer_get_bounds(window_get_root_layer(s_win));
  int maxw = b.size.w - SIDE * 2 - INDENT;   // 말풍선 최대 폭
  int y = GAP;
  for (int i = 0; i < s_count; i++) {
    GSize sz = graphics_text_layout_get_content_size(
        s_msgs[i].text, s_font, GRect(0, 0, maxw - PAD * 2, 4000),
        GTextOverflowModeWordWrap, GTextAlignmentLeft);
    s_msgs[i].w = sz.w + PAD * 2;
    if (s_msgs[i].w > maxw) s_msgs[i].w = maxw;
    if (s_msgs[i].w < 24) s_msgs[i].w = 24;
    s_msgs[i].h = sz.h + PAD * 2 + 4;   // +4: 글자 아래쪽 여유
    s_msgs[i].y = y;
    y += s_msgs[i].h + GAP;
  }
  int total = y + GAP;
  int view_h = b.size.h - TOP_H;
  if (total < view_h) total = view_h;
  layer_set_frame(s_chat, GRect(0, 0, b.size.w, total));
  scroll_layer_set_content_size(s_scroll, GSize(b.size.w, total));

  // 대화가 없으면 큰 Muse 그림과 안내를 보여 줌
  bool empty = (s_count == 0);
  layer_set_hidden(bitmap_layer_get_layer(s_big_layer), !empty);
  layer_set_hidden(text_layer_get_layer(s_hint), !empty);
  layer_mark_dirty(s_chat);
}

// 스크롤을 y 위치로 (범위 안으로 맞춤)
static void scroll_to_y(int y, bool animated) {
  GRect f = layer_get_frame(scroll_layer_get_layer(s_scroll));
  GSize c = scroll_layer_get_content_size(s_scroll);
  int maxy = c.h - f.size.h;
  if (maxy < 0) maxy = 0;
  if (y > maxy) y = maxy;
  if (y < 0) y = 0;
  scroll_layer_set_content_offset(s_scroll, GPoint(0, -y), animated);
}

// i번째 메시지의 처음이 보이도록 스크롤 (긴 답은 처음부터 읽게)
static void scroll_to_msg(int i) {
  if (i < 0 || i >= s_count) return;
  scroll_to_y(s_msgs[i].y - GAP, true);
}

// 한 화면씩 스크롤 (조금 겹치게)
static void scroll_page(int dir) {
  GRect f = layer_get_frame(scroll_layer_get_layer(s_scroll));
  int cur = -scroll_layer_get_content_offset(s_scroll).y;
  scroll_to_y(cur + dir * (f.size.h - 24), true);
}

static void set_status(const char *s) {
  snprintf(s_status, sizeof(s_status), "%s", s ? s : "");
  if (s_top) layer_mark_dirty(s_top);
}

// ---------- 그리기 ----------

// 위쪽 막대: 작은 Muse 아이콘 + "Muse" + 상태 글
static void top_update(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  graphics_context_set_fill_color(ctx, GColorWhite);
  graphics_fill_rect(ctx, b, 0, GCornerNone);
  if (s_icon) {
    graphics_context_set_compositing_mode(ctx, GCompOpSet);
    graphics_draw_bitmap_in_rect(ctx, s_icon, GRect(4, 2, 25, 25));
  }
  graphics_context_set_text_color(ctx, GColorBlack);
  graphics_draw_text(ctx, "Muse", fonts_get_system_font(FONT_KEY_GOTHIC_14_BOLD),
                     GRect(34, -2, b.size.w - 38, 16), GTextOverflowModeTrailingEllipsis,
                     GTextAlignmentLeft, NULL);
  graphics_context_set_text_color(ctx, GColorDarkGray);
  graphics_draw_text(ctx, s_status, fonts_get_system_font(FONT_KEY_GOTHIC_14),
                     GRect(34, 12, b.size.w - 38, 16), GTextOverflowModeTrailingEllipsis,
                     GTextAlignmentLeft, NULL);
  graphics_context_set_stroke_color(ctx, GColorLightGray);
  graphics_draw_line(ctx, GPoint(0, b.size.h - 1), GPoint(b.size.w, b.size.h - 1));
}

// 대화 말풍선: 내 말은 오른쪽 회색, Muse 말은 왼쪽 연노랑
static void chat_update(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  for (int i = 0; i < s_count; i++) {
    Msg *m = &s_msgs[i];
    int x = m->me ? b.size.w - SIDE - m->w : SIDE;
    GRect r = GRect(x, m->y, m->w, m->h);
    graphics_context_set_fill_color(ctx, m->me ? GColorLightGray : GColorPastelYellow);
    graphics_fill_rect(ctx, r, 6, GCornersAll);
    graphics_context_set_text_color(ctx, GColorBlack);
    graphics_draw_text(ctx, m->text, s_font,
                       GRect(x + PAD, m->y + PAD - 2, m->w - PAD * 2, m->h - PAD),
                       GTextOverflowModeWordWrap, GTextAlignmentLeft, NULL);
  }
}

// ---------- 폰과 통신 ----------

static void send_cmd(int cmd, const char *text) {
  DictionaryIterator *it;
  if (app_message_outbox_begin(&it) != APP_MSG_OK) {
    set_status("폰에 보낼 수 없음");
    return;
  }
  dict_write_uint8(it, MESSAGE_KEY_CMD, cmd);
  if (text) dict_write_cstring(it, MESSAGE_KEY_TEXT, text);
  s_last_cmd = cmd;
  app_message_outbox_send();
}

static void hello_timer_cb(void *data) {
  s_hello_timer = NULL;
  send_cmd(CMD_HELLO, NULL);
}

static void wait_timer_cb(void *data) {
  s_wait_timer = NULL;
  set_status("");   // 오래 답이 없으면 '답하는 중' 표시만 지움
}

// 숫자 값 꺼내기 (폰이 보낸 크기에 상관없이)
static int tuple_int(const Tuple *t) {
  if (!t) return 0;
  switch (t->length) {
    case 1: return t->type == TUPLE_INT ? t->value->int8 : t->value->uint8;
    case 2: return t->type == TUPLE_INT ? t->value->int16 : t->value->uint16;
    default: return t->type == TUPLE_INT ? (int)t->value->int32 : (int)t->value->uint32;
  }
}

static void phone_timer_cb(void *data) {
  s_phone_timer = NULL;
  if (!s_phone_ok) set_status("폰 도우미 응답 없음");
}

static void inbox_received(DictionaryIterator *iter, void *context) {
  Tuple *st = dict_find(iter, MESSAGE_KEY_STATUS);
  if (!st) return;
  s_phone_ok = true;
  Tuple *err = dict_find(iter, MESSAGE_KEY_ERRMSG);
  switch (tuple_int(st)) {
    case ST_HIST_BEGIN:
      clear_msgs();
      relayout();
      break;
    case ST_CHUNK: {
      int idx = tuple_int(dict_find(iter, MESSAGE_KEY_IDX));
      int total = tuple_int(dict_find(iter, MESSAGE_KEY_TOTAL));
      bool me = tuple_int(dict_find(iter, MESSAGE_KEY_FROMME)) != 0;
      bool hist = tuple_int(dict_find(iter, MESSAGE_KEY_HIST)) != 0;
      Tuple *tx = dict_find(iter, MESSAGE_KEY_TEXT);
      if (idx == 0) s_rx_len = 0;
      if (tx && tx->type == TUPLE_CSTRING) {
        int n = strlen(tx->value->cstring);
        if (s_rx_len + n > MAX_TEXT) n = MAX_TEXT - s_rx_len;
        memcpy(s_rx + s_rx_len, tx->value->cstring, n);
        s_rx_len += n;
      }
      s_rx[s_rx_len] = '\0';
      if (idx >= total - 1) {          // 마지막 조각이면 메시지 완성
        add_msg(s_rx, me);
        s_rx_len = 0;
        relayout();
        scroll_to_msg(s_count - 1);
        if (!hist && !me) {            // 새 Muse 답: 짧은 진동, '답하는 중' 지움
          vibes_short_pulse();
          if (s_wait_timer) { app_timer_cancel(s_wait_timer); s_wait_timer = NULL; }
          set_status("");
        }
      }
      break;
    }
    case ST_SENT:
      set_status("Muse가 답하는 중…");
      if (s_wait_timer) app_timer_cancel(s_wait_timer);
      s_wait_timer = app_timer_register(120000, wait_timer_cb, NULL);
      break;
    case ST_ERROR:
      vibes_double_pulse();
      set_status(err && err->type == TUPLE_CSTRING ? err->value->cstring : "오류");
      break;
    case ST_INFO:
      set_status(err && err->type == TUPLE_CSTRING ? err->value->cstring : "");
      break;
  }
}

static void outbox_failed(DictionaryIterator *iter, AppMessageResult reason, void *context) {
  if (s_last_cmd == CMD_HELLO && s_hello_tries < 5) {
    // 폰 도우미가 아직 연결 전일 수 있어서 2초 뒤 다시 인사
    s_hello_tries++;
    set_status("폰 연결 중…");
    s_hello_timer = app_timer_register(2000, hello_timer_cb, NULL);
  } else {
    set_status("폰에 못 보냄 (도우미 앱 확인)");
  }
}

static void outbox_sent(DictionaryIterator *iter, void *context) {
  if (s_last_cmd == CMD_SEND) set_status("보내는 중…");
}

// ---------- 음성 인식 ----------

static void dictation_cb(DictationSession *session, DictationSessionStatus status,
                         char *transcription, void *context) {
  if (status == DictationSessionStatusSuccess && transcription && transcription[0]) {
    add_msg(transcription, true);
    relayout();
    scroll_to_msg(s_count - 1);
    send_cmd(CMD_SEND, transcription);
  } else if (status != DictationSessionStatusFailureTranscriptionRejected) {
    set_status("음성 인식 실패");   // 취소(거절)는 조용히 넘어감
  }
}

// ---------- 버튼 ----------

static void select_click(ClickRecognizerRef r, void *ctx) {
  if (!s_dict) s_dict = dictation_session_create(512, dictation_cb, NULL);
  if (s_dict) dictation_session_start(s_dict);
  else set_status("음성 인식을 쓸 수 없음");
}
static void up_click(ClickRecognizerRef r, void *ctx) { scroll_page(-1); }
static void down_click(ClickRecognizerRef r, void *ctx) { scroll_page(1); }

static void click_config(void *ctx) {
  window_single_click_subscribe(BUTTON_ID_SELECT, select_click);
  window_single_repeating_click_subscribe(BUTTON_ID_UP, 200, up_click);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, 200, down_click);
}

// ---------- 창 ----------

static void win_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  GRect b = layer_get_bounds(root);
  window_set_background_color(w, GColorWhite);

  s_scroll = scroll_layer_create(GRect(0, TOP_H, b.size.w, b.size.h - TOP_H));
  scroll_layer_set_shadow_hidden(s_scroll, true);
  layer_add_child(root, scroll_layer_get_layer(s_scroll));
  s_chat = layer_create(GRect(0, 0, b.size.w, b.size.h - TOP_H));
  layer_set_update_proc(s_chat, chat_update);
  scroll_layer_add_child(s_scroll, s_chat);

  // 빈 화면: 큰 Muse 그림 + 안내
  s_big_layer = bitmap_layer_create(GRect((b.size.w - 100) / 2, TOP_H + 14, 100, 100));
  bitmap_layer_set_bitmap(s_big_layer, s_big);
  bitmap_layer_set_compositing_mode(s_big_layer, GCompOpSet);
  layer_add_child(root, bitmap_layer_get_layer(s_big_layer));
  s_hint = text_layer_create(GRect(SIDE, TOP_H + 122, b.size.w - SIDE * 2, 60));
  text_layer_set_text(s_hint, "가운데 버튼을 누르고\nMuse에게 말해 보세요");
  text_layer_set_font(s_hint, fonts_get_system_font(FONT_KEY_GOTHIC_18));
  text_layer_set_text_alignment(s_hint, GTextAlignmentCenter);
  layer_add_child(root, text_layer_get_layer(s_hint));

  s_top = layer_create(GRect(0, 0, b.size.w, TOP_H));
  layer_set_update_proc(s_top, top_update);
  layer_add_child(root, s_top);

  window_set_click_config_provider(w, click_config);
  relayout();
}

static void win_unload(Window *w) {
  layer_destroy(s_top); s_top = NULL;
  text_layer_destroy(s_hint);
  bitmap_layer_destroy(s_big_layer);
  layer_destroy(s_chat);
  scroll_layer_destroy(s_scroll);
}

static void init(void) {
  s_font = fonts_get_system_font(FONT_KEY_GOTHIC_18);
  s_icon = gbitmap_create_with_resource(RESOURCE_ID_MENU_ICON);
  s_big = gbitmap_create_with_resource(RESOURCE_ID_MUSE_BIG);

  app_message_register_inbox_received(inbox_received);
  app_message_register_outbox_failed(outbox_failed);
  app_message_register_outbox_sent(outbox_sent);
  app_message_open(2048, 1024);

  s_win = window_create();
  window_set_window_handlers(s_win, (WindowHandlers){ .load = win_load, .unload = win_unload });
  window_stack_push(s_win, true);

#ifdef DEMO
  // 빌드 컴퓨터 화면 확인용 예시 대화 (실제 앱에는 들어가지 않음)
  add_msg("Hi Muse, what's the weather like today?", true);
  add_msg("Good morning! It looks clear in Gumi today, around 3 to 11 degrees. A light jacket should be enough. Do you have plans outside?", false);
  add_msg("Remind me what we talked about yesterday", true);
  add_msg("Yesterday we talked about your Pebble watch app and testing the reply channel late at night.", false);
  relayout();
  scroll_to_msg(s_count - 1);
  set_status("DEMO");
#else
  set_status("폰 연결 중…");
  s_hello_timer = app_timer_register(400, hello_timer_cb, NULL);
  s_phone_timer = app_timer_register(12000, phone_timer_cb, NULL);
#endif
}

static void deinit(void) {
  if (s_dict) dictation_session_destroy(s_dict);
  window_destroy(s_win);
  clear_msgs();
  gbitmap_destroy(s_icon);
  gbitmap_destroy(s_big);
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
