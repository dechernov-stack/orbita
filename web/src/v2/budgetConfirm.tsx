// Окно подтверждения дорогого вызова ИИ (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, Б3):
// после 80 % лимита сервер отвечает 409 со словами и оценкой; клиент
// спрашивает человека этим окном и повторяет запрос с согласием. Считает и
// решает сервер — здесь только вопрос.
import { useEffect, useRef, useState } from 'react'
import { ConfirmBox, type ConfirmRequest } from '../ui/Confirm'
import { задатьПодтверждениеБюджета } from './api'

export function BudgetConfirmHost() {
  const [запрос, setЗапрос] = useState<ConfirmRequest | null>(null)
  const ответ = useRef<((да: boolean) => void) | null>(null)

  useEffect(() => {
    задатьПодтверждениеБюджета((слова) => new Promise<boolean>((resolve) => {
      ответ.current = resolve
      setЗапрос({
        question: `${слова}`,
        ok: 'Выполнить вызов',
        onOk: () => { ответ.current?.(true); ответ.current = null },
      })
    }))
    return () => задатьПодтверждениеБюджета(null)
  }, [])

  return (
    <ConfirmBox
      request={запрос}
      onClose={() => { ответ.current?.(false); ответ.current = null; setЗапрос(null) }}
    />
  )
}
