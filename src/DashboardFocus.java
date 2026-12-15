package ca.qp.afterimage;

/** The first OK changes navigation mode, so a held key cannot enter a second page. */
final class DashboardFocus {
  enum Mode {
    BROWSE,
    TABS,
    CONTENT
  }

  enum Card {
    SPOTLIGHT,
    RADAR,
    WEATHER,
    TEAMS,
    ART,
    DAYLIGHT
  }

  enum Action {
    NONE,
    WALLPAPER,
    BACK,
    MENU,
    OPEN,
    PREV,
    NEXT,
    TAB_KEY
  }

  Mode mode = Mode.BROWSE;
  Card card = Card.ART;
  int tab, radarIndex, radarCount;
  private Card aboveDaylight = Card.SPOTLIGHT;
  boolean cinema = true, sports = true, art = true;
  private Mode pressed;
  private int pressedTab;

  void configure(boolean cinema, boolean sports, boolean art) {
    this.cinema = cinema;
    this.sports = sports;
    this.art = art;
    if (!enabled(tab)) {
      tab = 0;
      mode = Mode.TABS;
    }
    if (card == Card.DAYLIGHT
        && (this.aboveDaylight == Card.ART && !art
            || aboveDaylight == Card.RADAR && !cinema
            || aboveDaylight == Card.TEAMS && !sports)) aboveDaylight = Card.SPOTLIGHT;
    if (card == Card.ART && !art || card == Card.RADAR && !cinema || card == Card.TEAMS && !sports)
      card = Card.SPOTLIGHT;
  }

  boolean enabled(int i) {
    return i == 0 || i == 1 && cinema || i == 2 && sports;
  }

  private void moveTab(int step) {
    for (int i = tab + step; i >= 0 && i < 3; i += step)
      if (enabled(i)) {
        tab = i;
        break;
      }
  }

  void reset() {
    mode = Mode.BROWSE;
    tab = radarIndex = 0;
    card = art ? Card.ART : Card.SPOTLIGHT;
  }

  Action key(String key, boolean repeat) {
    if (!repeat) {
      pressed = mode;
      pressedTab = tab;
    } else if (pressed != mode || pressedTab != tab || !key.startsWith("Arrow")) return Action.NONE;
    if (key.equals("m")) return Action.MENU;
    if (key.equals("Escape")) {
      if (mode == Mode.BROWSE) return Action.BACK;
      if (mode == Mode.CONTENT && tab != 0) mode = Mode.TABS;
      else reset();
      return Action.NONE;
    }
    if (mode == Mode.BROWSE) {
      switch (key) {
        case "ArrowLeft":
        case "ArrowRight":
          mode = Mode.TABS;
          if (key.equals("ArrowRight")) moveTab(1);
          break;
        case "ArrowDown":
          return Action.BACK;
        case "ArrowUp":
          return Action.WALLPAPER;
        case "Enter":
          mode = Mode.CONTENT;
          break;
      }
      return Action.NONE;
    }
    int dx = key.equals("ArrowRight") ? 1 : key.equals("ArrowLeft") ? -1 : 0;
    int dy = key.equals("ArrowDown") ? 1 : key.equals("ArrowUp") ? -1 : 0;
    if (mode == Mode.TABS) {
      if (dx != 0) moveTab(dx);
      if (tab == 2 && dy < 0) {
        mode = Mode.CONTENT;
        return Action.TAB_KEY;
      }
      if (dy > 0 || key.equals("Enter")) {
        mode = Mode.CONTENT;
        if (tab == 0) card = Card.SPOTLIGHT;
      }
      return Action.NONE;
    }
    if (tab != 0) {
      if (repeat && dy < 0) {
        mode = Mode.TABS;
        return Action.NONE;
      }
      return Action.TAB_KEY;
    }
    if (key.equals("Enter")) return Action.OPEN;
    if (dy > 0
        && (card == Card.RADAR
            || card == Card.ART
            || card == Card.TEAMS && !art
            || card == Card.WEATHER && !sports && !art
            || card == Card.SPOTLIGHT && !cinema)) {
      aboveDaylight = card;
      card = Card.DAYLIGHT;
      return Action.NONE;
    }
    switch (card) {
      case DAYLIGHT:
        if (dy < 0) card = aboveDaylight;
        break;
      case SPOTLIGHT:
        if (dy < 0) mode = Mode.TABS;
        if (dy > 0) card = Card.RADAR;
        if (dx > 0) card = Card.WEATHER;
        if (key.equals("Previous")) return Action.PREV;
        if (key.equals("Next")) return Action.NEXT;
        break;
      case RADAR:
        if (dy < 0) card = Card.SPOTLIGHT;
        if (dx < 0) radarIndex = 0;
        if (dx > 0) {
          if (radarIndex + 1 < radarCount) radarIndex++;
          else card = art ? Card.ART : sports ? Card.TEAMS : Card.WEATHER;
        }
        break;
      case WEATHER:
        if (dx < 0) card = Card.SPOTLIGHT;
        if (dy < 0) mode = Mode.TABS;
        if (dy > 0) card = sports ? Card.TEAMS : art ? Card.ART : Card.WEATHER;
        break;
      case TEAMS:
        if (dx < 0) card = Card.SPOTLIGHT;
        if (dy < 0) card = Card.WEATHER;
        if (dy > 0 && art) card = Card.ART;
        break;
      case ART:
        if (dx < 0) {
          card = cinema ? Card.RADAR : Card.SPOTLIGHT;
          radarIndex = Math.max(0, radarCount - 1);
        }
        if (dy < 0) card = sports ? Card.TEAMS : Card.WEATHER;
        break;
    }
    return Action.NONE;
  }
}
