package techzone.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;

class CheckoutReconciliationJobTest {
    @Test void boundsEachSweepContinuesAfterOneOrderFailsAndWrapsTheCursor() {
        var checkout=mock(CheckoutUseCase.class);var notifications=mock(NotificationDispatchUseCase.class);
        when(checkout.findNextPendingCheckoutId(0)).thenReturn(10L);
        when(checkout.findNextPendingCheckoutId(10)).thenReturn(20L);
        when(checkout.findNextPendingCheckoutId(20)).thenReturn(null);
        doThrow(new IllegalStateException("one provider unavailable")).when(checkout).reconcile(10);
        var job=new CheckoutReconciliationJob(checkout,notifications,2);
        job.reconcilePending();
        verify(checkout).reconcile(10);verify(checkout).reconcile(20);
        verify(checkout,never()).findNextPendingCheckoutId(20);
        job.reconcilePending();job.reconcilePending();
        verify(checkout,times(2)).reconcile(10);verify(checkout,times(2)).reconcile(20);
        assertThatThrownBy(()->new CheckoutReconciliationJob(checkout,notifications,0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void notificationSweepFailureDoesNotKillSubsequentSchedules() {
        var notifications=mock(NotificationDispatchUseCase.class);
        doThrow(new IllegalStateException("DB offline")).doNothing().when(notifications).dispatchDue();
        var job=new CheckoutReconciliationJob(mock(CheckoutUseCase.class),notifications,2);
        job.dispatchConfirmations();job.dispatchConfirmations();
        verify(notifications,times(2)).dispatchDue();
    }
}
