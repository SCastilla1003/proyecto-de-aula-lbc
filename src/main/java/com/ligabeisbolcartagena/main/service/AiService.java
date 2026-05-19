package com.ligabeisbolcartagena.main.service;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/**
 * Servicio que usa Spring AI + Claude (Anthropic) para generar
 * explicaciones enriquecidas sobre las predicciones de partidos.
 */
@Service
public class AiService {

    private final ChatClient chatClient;

    public AiService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    /**
     * Genera una explicación narrativa del resultado de la predicción
     * usando inteligencia artificial (Claude de Anthropic).
     *
     * @param localVisitante  "Local" o "Visitante"
     * @param rachaUlt3       Victorias en los últimos 3 partidos (0-3)
     * @param promFavor       Promedio de carreras a favor
     * @param promContra      Promedio de carreras en contra
     * @param rivalFuerza     "Alta", "Media" o "Baja"
     * @param resultado       "Si" (gana) o "No" (pierde)
     * @param confianza       Porcentaje de confianza del modelo Weka
     * @return Texto explicativo generado por la IA
     */
    public String generarExplicacion(
            String localVisitante,
            double rachaUlt3,
            double promFavor,
            double promContra,
            String rivalFuerza,
            String resultado,
            double confianza) {

        String prediccionTexto = resultado.equals("Si") ? "GANARÁ" : "PERDERÁ";

        String prompt = String.format("""
                Eres un analista experto en béisbol de la Liga de Béisbol de Cartagena, Colombia.
                Un modelo de machine learning (Weka) ha predicho que el equipo %s el próximo partido,
                con una confianza del %.1f%%.

                Los datos del equipo son:
                - Condición: %s
                - Victorias en los últimos 3 partidos: %.0f de 3
                - Promedio de carreras a favor: %.2f
                - Promedio de carreras en contra: %.2f
                - Fuerza del rival: %s

                Proporciona una explicación clara, motivadora y en español de máximo 4 oraciones
                que justifique esta predicción basándote en los datos. Usa lenguaje deportivo
                pero accesible para cualquier aficionado al béisbol.
                No uses listas, escribe en forma de párrafo continuo.
                """,
                prediccionTexto,
                confianza,
                localVisitante,
                rachaUlt3,
                promFavor,
                promContra,
                rivalFuerza);

        try {
            return chatClient.prompt(prompt).call().content();
        } catch (Exception e) {
            // Si la IA falla, devuelve mensaje genérico para no romper la app
            return "El análisis de inteligencia artificial no está disponible en este momento. " +
                   "El modelo Weka predice que el equipo " + prediccionTexto + " con una " +
                   "confianza del " + String.format("%.1f", confianza) + "%.";
        }
    }
}
