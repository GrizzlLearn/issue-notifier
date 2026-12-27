import { useState, useEffect, useRef, useCallback } from 'react';

/** При повторном сохранении отсчитывает задержку заново. */
export function useSuccessTimer(delay = 2500) {
  const [success, setSuccess] = useState(false);
  const timerRef = useRef(null);
  useEffect(() => () => clearTimeout(timerRef.current), []);
  // При двух быстрых сохранениях старый таймер мог бы скрыть второе подтверждение
  // почти сразу после его появления.
  const showSuccess = useCallback(() => {
    setSuccess(true);
    clearTimeout(timerRef.current);
    timerRef.current = setTimeout(() => setSuccess(false), delay);
  }, [delay]);
  return [success, showSuccess];
}
