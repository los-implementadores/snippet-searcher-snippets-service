package org.snippetsearcher.snippets.language;

/** Coordinates cancellation with an upstream connection that may still be opening. */
public final class RunCancellation {
  private boolean cancelled;
  private Runnable close;

  public synchronized void onCancel(Runnable action) {
    if (cancelled) {
      action.run();
    } else {
      close = action;
    }
  }

  public synchronized void cancel() {
    if (!cancelled) {
      cancelled = true;
      if (close != null) {
        close.run();
      }
    }
  }
}
