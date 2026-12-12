package org.snippetsearcher.snippets.language;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class RunCancellationTest {
  @Test
  void disconnectBeforeTheResponseArrivesStillClosesTheResponse() {
    RunCancellation cancellation = new RunCancellation();
    Runnable close = mock(Runnable.class);
    cancellation.cancel();
    cancellation.onCancel(close);
    verify(close).run();
  }

  @Test
  void repeatedCancellationClosesAnEstablishedConnectionOnlyOnce() {
    RunCancellation cancellation = new RunCancellation();
    Runnable close = mock(Runnable.class);
    cancellation.onCancel(close);
    cancellation.cancel();
    cancellation.cancel();
    verify(close, times(1)).run();
  }
}
