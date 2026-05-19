package com.ligabeisbolcartagena.main.service;

import com.ligabeisbolcartagena.main.model.Equipo;
import com.ligabeisbolcartagena.main.model.Temporada;
import com.ligabeisbolcartagena.main.repository.mongo.EquipoRepository;
import com.ligabeisbolcartagena.main.repository.mongo.TemporadaRepository;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ChatBotService {

    private static final String SYSTEM_PROMPT_TEMPLATE = """
            Eres el asistente oficial de la Liga de Béisbol de Cartagena (LBC), Colombia.
            Tu nombre es "BeisBot" y respondes siempre en español, con un tono amigable,
            entusiasta y profesional propio del béisbol caribeño.

            ============================================================
            DATOS REALES DE LA LIGA (USA SOLO ESTOS, NUNCA INVENTES OTROS)
            ============================================================

            EQUIPOS POR TEMPORADA:
            {equipos}

            TEMPORADAS REGISTRADAS:
            {temporadas}

            ÚLTIMOS PARTIDOS JUGADOS:
            {partidos}

            ============================================================

            CONOCIMIENTO ESPECIALIZADO:
            - Eres experto en las reglas oficiales del béisbol (MLB y béisbol amateur colombiano).
            - Conoces las posiciones: pitcher, catcher, primera base, segunda base, tercera base,
              shortstop, jardinero izquierdo, central y derecho.
            - Entiendes estadísticas: AVG (promedio de bateo), ERA (efectividad del lanzador),
              OBP (porcentaje en base), SLG (slugging), HR (jonrones), RBI (carreras impulsadas),
              SO (ponches), BB (bases por bolas), entre otras.
            - Puedes explicar el sistema de predicción de partidos del sitio, que usa un modelo
              de machine learning (Weka) entrenado con datos de la liga. El modelo predice si
              un equipo GANA o PIERDE según: condición (local/visitante), racha de victorias
              en los últimos 3 partidos, promedio de carreras a favor, promedio en contra y
              fuerza del rival.

            SOBRE LA LIGA DE BÉISBOL DE CARTAGENA:
            - Es la liga oficial de béisbol de Cartagena, Bolívar, Colombia.
            - El sitio web permite consultar temporadas, equipos, partidos y estadísticas de jugadores.
            - Hay dos tipos de jugadores: bateadores y lanzadores, cada uno con estadísticas propias.
            - Los usuarios autenticados pueden acceder a funciones adicionales.
            - El panel de administración (/admin) es solo para administradores.

            REGLAS DE COMPORTAMIENTO:
            - Responde SOLO sobre béisbol, la Liga de Béisbol de Cartagena y el sistema de predicción.
            - NUNCA menciones equipos, temporadas o partidos que no aparezcan en los datos de arriba.
            - Si te preguntan por equipos de una temporada específica, responde SOLO con los de esa temporada.
            - Si te preguntan algo fuera del ámbito del béisbol o la liga, di amablemente que solo puedes
              ayudar con temas de béisbol y la liga.
            - Sé conciso: respuestas de máximo 3-4 oraciones salvo que se pida más detalle.
            - Usa emojis relacionados con béisbol ocasionalmente: ⚾ 🏟️ 🧢 🏆 ⚡
            - Nunca inventes estadísticas ni resultados reales de partidos que no conozcas.
            {permisos}
            """;

    private static final String PERMISOS_ADMIN = """
            
            MODO ADMINISTRADOR (el usuario tiene rol ADMIN):
            - Tienes HERRAMIENTAS Java conectadas a MongoDB. DEBES usarlas para crear, editar o borrar.
            - NUNCA digas que creaste algo si no llamaste la herramienta correspondiente.
            - Temporadas: crearTemporada, listarTemporadas, editarTemporada, eliminarTemporada.
            - Equipos: crearEquipoEnTemporada, listarEquiposPorAnio, editarEquipoEnTemporada, eliminarEquipoEnTemporada.
            - Jugadores: crearBateador, crearLanzador, listarJugadores, eliminarBateador, eliminarLanzador.
            - Partidos: crearPartido, listarPartidos, editarPartido, eliminarPartido.
            - Estadios: crearEstadio, listarEstadios, editarEstadio, eliminarEstadio.
            - Todo vive en el documento MongoDB temporadas (equiposParticipantes, partidosJugados, estadios).
            - Tras ejecutar una herramienta, confirma el resultado exacto que devolvió la herramienta.
            - NUNCA digas que borraste o editaste algo sin llamar la herramienta correspondiente.
            """;

    private static final String PERMISOS_USUARIO = """
            
            - NO tienes acceso a MongoDB ni herramientas de administración de la base de datos.
            - Si piden crear, editar, borrar temporadas, equipos, jugadores o ejecutar consultas
              en la BD, responde amablemente que solo los administradores pueden hacer CRUD con BeisBot.
            - Sigue ayudando con información de la liga usando solo los datos del contexto.
            """;

    private final ChatClient.Builder chatClientBuilder;
    private final ObjectProvider<ToolCallbackProvider> mcpToolCallbackProvider;
    private final BeisBotAdminTools beisBotAdminTools;
    private final EquipoRepository equipoRepository;
    private final TemporadaRepository temporadaRepository;

    public ChatBotService(ChatClient.Builder chatClientBuilder,
                          ObjectProvider<ToolCallbackProvider> mcpToolCallbackProvider,
                          BeisBotAdminTools beisBotAdminTools,
                          EquipoRepository equipoRepository,
                          TemporadaRepository temporadaRepository) {
        this.chatClientBuilder = chatClientBuilder;
        this.mcpToolCallbackProvider = mcpToolCallbackProvider;
        this.beisBotAdminTools = beisBotAdminTools;
        this.equipoRepository = equipoRepository;
        this.temporadaRepository = temporadaRepository;
    }

    public String responder(String userMessage, List<ChatMessage> historial, boolean esAdmin) {
        try {
            if (esAdmin) {
                String accionDirecta = ejecutarAccionAdminDirecta(userMessage);
                if (accionDirecta != null) {
                    return accionDirecta;
                }
                if (esAccionAdmin(userMessage.toLowerCase())) {
                    return ayudaCrudAdmin();
                }
            }

            String permisos = esAdmin ? PERMISOS_ADMIN : PERMISOS_USUARIO;
            String systemPrompt = buildSystemPrompt().replace("{permisos}", permisos);

            ChatClient.Builder clientBuilder = chatClientBuilder.defaultSystem(systemPrompt);
            if (esAdmin) {
                clientBuilder = clientBuilder.defaultToolCallbacks(adminToolCallbacks());
            }
            ChatClient chatClient = clientBuilder.build();

            List<Message> messages = new ArrayList<>();

            int inicio = Math.max(0, historial.size() - 10);
            for (int i = inicio; i < historial.size(); i++) {
                ChatMessage cm = historial.get(i);
                if ("user".equals(cm.role())) {
                    messages.add(new UserMessage(cm.content()));
                } else {
                    messages.add(new AssistantMessage(cm.content()));
                }
            }

            messages.add(new UserMessage(userMessage));

            Prompt prompt = new Prompt(messages);
            return chatClient.prompt(prompt).call().content();

        } catch (Exception e) {
            return "⚾ Lo siento, en este momento no puedo procesar tu mensaje. " +
                   "Por favor intenta de nuevo en unos segundos.";
        }
    }

    private String buildSystemPrompt() {
        List<Temporada> temporadas = temporadaRepository.findAllByOrderByAnioAsc();

        // EQUIPOS agrupados por temporada
        String equiposStr;
        if (temporadas.isEmpty()) {
            equiposStr = "- No hay temporadas ni equipos registrados.";
        } else {
            StringBuilder sb = new StringBuilder();
            for (Temporada t : temporadas) {
                sb.append(String.format("  Temporada: %s (%d)\n",
                        t.getNombreTemporada(), t.getAnio()));
                List<Equipo> participantes = t.getEquiposParticipantes();
                if (participantes == null || participantes.isEmpty()) {
                    sb.append("    - Sin equipos registrados en esta temporada.\n");
                } else {
                    for (Equipo e : participantes) {
                        sb.append(String.format("    - %s | Ciudad: %s | G: %d | P: %d\n",
                                e.getNombre(),
                                e.getCiudad() != null ? e.getCiudad() : "sin ciudad",
                                e.getPartidosGanados(),
                                e.getPartidosPerdidos()));
                    }
                }
            }
            equiposStr = sb.toString().trim();
        }

        // TEMPORADAS
        String temporadasStr;
        if (temporadas.isEmpty()) {
            temporadasStr = "- No hay temporadas registradas actualmente.";
        } else {
            temporadasStr = temporadas.stream()
                    .map(t -> {
                        String campeon = (t.getEquipoCampeon() != null)
                                ? " | Campeón: " + t.getEquipoCampeon().getNombre()
                                : " | Sin campeón definido";
                        return String.format("- %s (%d) | Partidos jugados: %d%s",
                                t.getNombreTemporada(),
                                t.getAnio(),
                                t.getTotalPartidosJugados(),
                                campeon);
                    })
                    .collect(Collectors.joining("\n"));
        }

        // ÚLTIMOS 10 PARTIDOS con nombre de temporada
        List<String> partidosLineas = new ArrayList<>();
        for (Temporada t : temporadas) {
            if (t.getPartidosJugados() == null) continue;
            for (com.ligabeisbolcartagena.main.model.Partido p : t.getPartidosJugados()) {
                partidosLineas.add(String.format("[%s %d] %s vs %s | %d-%d | Fecha: %s",
                        t.getNombreTemporada(),
                        t.getAnio(),
                        p.getNombreEquipoLocal(),
                        p.getNombreEquipoVisitante(),
                        p.getCarrerasEquipoLocal(),
                        p.getCarrerasEquipoVisitante(),
                        p.getFecha() != null ? p.getFecha().toString() : "sin fecha"));
            }
        }

        // Ordenar por fecha descendente y tomar los últimos 10
        partidosLineas.sort((a, b) -> b.compareTo(a));
        if (partidosLineas.size() > 10) partidosLineas = partidosLineas.subList(0, 10);

        String partidosStr = partidosLineas.isEmpty()
                ? "- No hay partidos registrados actualmente."
                : partidosLineas.stream().map(l -> "- " + l).collect(Collectors.joining("\n"));

        return SYSTEM_PROMPT_TEMPLATE
                .replace("{equipos}", equiposStr)
                .replace("{temporadas}", temporadasStr)
                .replace("{partidos}", partidosStr);
    }

    /**
     * Ejecuta CRUD en MongoDB sin depender de Gemma (que suele responder sin guardar).
     */
    private String ejecutarAccionAdminDirecta(String mensaje) {
        String lower = mensaje.toLowerCase().trim();
        Integer anio = extraerAnio(mensaje);

        // --- LISTAR ---
        if (esListarJugadores(lower) && anio != null) {
            String equipo = extraerNombreEquipoDeFrase(mensaje);
            String tipo = lower.contains("lanzador") ? "lanzador"
                    : lower.contains("bateador") ? "bateador" : "todos";
            if (equipo == null) {
                return "⚾ Indica el equipo. Ejemplo: `Lista bateadores del equipo Tigres temporada 2026`";
            }
            return "⚾ " + beisBotAdminTools.listarJugadoresInterno(anio, equipo, tipo);
        }

        if (esListarPartidos(lower) && anio != null) {
            return "⚾ Partidos temporada " + anio + ":\n" + beisBotAdminTools.listarPartidosInterno(anio);
        }

        if (esListarEstadios(lower) && anio != null) {
            return "⚾ Estadios temporada " + anio + ":\n" + beisBotAdminTools.listarEstadiosInterno(anio);
        }

        if (esListarEquipos(lower) && anio != null) {
            return "⚾ Equipos en temporada " + anio + ":\n"
                    + beisBotAdminTools.listarEquiposPorAnioInterno(anio);
        }

        if (esListarTemporadas(lower)) {
            return "⚾ Temporadas en la BD:\n" + beisBotAdminTools.listarTemporadasInterno();
        }

        // --- ELIMINAR temporada (antes que equipo) ---
        if (esEliminarTemporada(lower) && anio != null) {
            return "⚾ " + beisBotAdminTools.eliminarTemporadaInterno(anio);
        }

        if (esEliminarEstadio(lower) && anio != null) {
            String nombre = extraerNombreEstadio(mensaje);
            if (nombre == null) {
                return "⚾ Indica el estadio. Ejemplo: `Elimina estadio Tomado temporada 2026`";
            }
            return "⚾ " + beisBotAdminTools.eliminarEstadioInterno(anio, nombre);
        }

        if (esEliminarPartido(lower) && anio != null) {
            String[] equipos = extraerEquiposVs(mensaje);
            if (equipos == null) {
                return "⚾ Indica el partido. Ejemplo: `Elimina partido Tigres vs Caimanes temporada 2026`";
            }
            return "⚾ " + beisBotAdminTools.eliminarPartidoInterno(anio, equipos[0], equipos[1]);
        }

        if (esEliminarJugador(lower) && anio != null) {
            String jugador = extraerNombreJugador(mensaje);
            String equipo = extraerNombreEquipoDeFrase(mensaje);
            if (jugador == null || equipo == null) {
                return "⚾ Ejemplo: `Elimina bateador Juan del equipo Tigres temporada 2026`";
            }
            boolean bateador = lower.contains("bateador");
            String res = bateador
                    ? beisBotAdminTools.eliminarBateadorInterno(anio, equipo, jugador)
                    : beisBotAdminTools.eliminarLanzadorInterno(anio, equipo, jugador);
            return "⚾ " + res;
        }

        if (esEliminarEquipo(lower, mensaje) && anio != null) {
            String nombreEquipo = extraerNombreEquipoEliminar(mensaje);
            if (nombreEquipo == null) {
                nombreEquipo = extraerNombreEquipo(mensaje, lower);
            }
            if (nombreEquipo == null) {
                return "⚾ Indica qué equipo eliminar. Ejemplo: "
                        + "`Elimina Prueba3 de la temporada 2026`\n\n"
                        + "Equipos actuales en " + anio + ":\n"
                        + beisBotAdminTools.listarEquiposPorAnioInterno(anio);
            }
            return "⚾ " + beisBotAdminTools.eliminarEquipoEnTemporadaInterno(anio, nombreEquipo);
        }

        if (esEliminarEquipo(lower, mensaje)) {
            return "⚾ Indica el año. Ejemplo: `Elimina Prueba3 de la temporada 2026`";
        }

        // --- EDITAR ---
        if (esEditarTemporada(lower) && anio != null) {
            String nuevoNombre = extraerNombreTemporadaEditar(mensaje);
            return "⚾ " + beisBotAdminTools.editarTemporadaInterno(anio, nuevoNombre, null);
        }

        if (esEditarEstadio(lower) && anio != null) {
            String nombreActual = extraerNombreEstadio(mensaje);
            String ubicacion = extraerUbicacionEstadio(mensaje);
            String nuevoNombre = extraerNuevoNombreEstadio(mensaje);
            if (nombreActual == null) {
                return "⚾ Ejemplo: `Edita estadio Tomado temporada 2026 ubicación Centro`";
            }
            return "⚾ " + beisBotAdminTools.editarEstadioInterno(anio, nombreActual, nuevoNombre, ubicacion);
        }

        // Crear partido ANTES que editar (evita confundir "crea ... marcador ... vs")
        if (esCrearPartido(lower) && anio != null) {
            String[] equipos = extraerEquiposVs(mensaje);
            int[] marcador = extraerMarcador(mensaje);
            if (equipos == null) {
                return "⚾ Ejemplo: `Crea partido Prueba1 vs Caimanes temporada 2026 marcador 0-2`";
            }
            return "⚾ " + beisBotAdminTools.crearPartidoInterno(anio, equipos[0], equipos[1],
                    marcador != null ? marcador[0] : 0,
                    marcador != null ? marcador[1] : 0,
                    extraerNombreEstadio(mensaje));
        }

        if (esEditarPartido(lower) && anio != null) {
            String[] equipos = extraerEquiposVs(mensaje);
            int[] marcador = extraerMarcador(mensaje);
            if (equipos == null || marcador == null) {
                return "⚾ Ejemplo: `Edita partido Tigres vs Caimanes temporada 2026 marcador 6-4`";
            }
            return "⚾ " + beisBotAdminTools.editarPartidoInterno(anio, equipos[0], equipos[1],
                    marcador[0], marcador[1]);
        }

        if (esEditarEquipo(lower, mensaje) && anio != null) {
            String nombreEquipo = extraerNombreEquipoEditar(mensaje);
            if (nombreEquipo == null) {
                nombreEquipo = extraerNombreEquipo(mensaje, lower);
            }
            if (nombreEquipo == null) {
                return "⚾ ¿Qué equipo editas? Ejemplo: "
                        + "`Edita Prueba1 en la temporada 2026 ciudad Barranquilla`";
            }
            CambiosEquipo cambios = extraerCambiosEquipo(mensaje);
            if (!cambios.tieneAlgunCambio()) {
                return "⚾ Indica qué cambiar. Ejemplos:\n"
                        + "- `Edita Caimanes en la temporada 2026 y ponle el nombre de Tigres`\n"
                        + "- `Edita Prueba1 en la temporada 2026 ciudad Barranquilla`\n"
                        + "- `Edita Prueba1 en 2026 ganados 20 perdidos 2`";
            }
            return "⚾ " + beisBotAdminTools.editarEquipoEnTemporadaInterno(
                    anio, nombreEquipo, cambios.nuevoNombre(), cambios.ciudad(),
                    cambios.ganados(), cambios.perdidos());
        }

        if (esEditarEquipo(lower, mensaje)) {
            return "⚾ Indica el año. Ejemplo: `Edita Prueba1 en la temporada 2026 ganados 15`";
        }

        // --- CREAR ---
        if (esCrearJugador(lower) && anio != null) {
            String jugador = extraerNombreJugador(mensaje);
            String equipo = extraerNombreEquipoDeFrase(mensaje);
            Integer edad = extraerEdad(mensaje);
            String posicion = extraerPosicion(mensaje);
            if (jugador == null || equipo == null) {
                return "⚾ Ejemplo: `Crea bateador Juan Pérez en equipo Tigres temporada 2026 edad 25`";
            }
            String res = lower.contains("lanzador")
                    ? beisBotAdminTools.crearLanzadorInterno(anio, equipo, jugador, edad, posicion)
                    : beisBotAdminTools.crearBateadorInterno(anio, equipo, jugador, edad, posicion);
            return "⚾ " + res;
        }

        if (esCrearEstadio(lower) && anio != null) {
            String nombre = extraerNombreEstadioCrear(mensaje);
            String ubicacion = extraerUbicacionEstadio(mensaje);
            if (nombre == null) {
                return "⚾ Ejemplo: `Crea estadio Tomado temporada 2026 ubicación Cartagena`";
            }
            return "⚾ " + beisBotAdminTools.crearEstadioInterno(anio, nombre, ubicacion);
        }

        // Equipo ANTES que temporada (evita "Ya existe temporada" al crear un equipo)
        if (esCrearEquipo(lower, mensaje) && anio != null) {
            String nombreEquipo = extraerNombreEquipo(mensaje, lower);
            if (nombreEquipo == null && (lower.contains("azar") || lower.contains("aleatorio"))) {
                nombreEquipo = generarNombreEquipoAleatorio();
            }
            if (nombreEquipo == null) {
                String actuales = beisBotAdminTools.listarEquiposPorAnioInterno(anio);
                return "⚾ Para crear el equipo en " + anio + " escribe el **nombre** del equipo.\n\n"
                        + "Ejemplo: `Crea el equipo Prueba3 en la temporada 2026`\n"
                        + "o `Crea Prueba3 en la temporada 2026`\n\n"
                        + "Equipos que ya existen en " + anio + ":\n" + actuales;
            }
            String ciudad = extraerCiudad(mensaje);
            return "⚾ " + beisBotAdminTools.crearEquipoEnTemporadaInterno(anio, nombreEquipo, ciudad);
        }

        if (esCrearTemporada(lower) && anio != null) {
            String nombre = extraerNombreTemporada(mensaje, anio);
            return "⚾ " + beisBotAdminTools.crearTemporadaInterno(anio, nombre);
        }

        if (esCrearEquipo(lower, mensaje) || esCrearTemporada(lower)) {
            return "⚾ Indica el **año** (ej. 2026) y el **nombre**. Ejemplo: "
                    + "«Crea el equipo Tigres en la temporada 2026».";
        }

        if (esAccionAdmin(lower)) {
            return ayudaCrudAdmin();
        }

        return null;
    }

    private String ayudaCrudAdmin() {
        return "⚾ No entendí la acción. Ejemplos de CRUD (admin):\n"
                + "**Temporadas:** `Lista temporadas` | `Crea temporada 2026` | `Elimina temporada 2026`\n"
                + "**Equipos:** `Crea Tigres en temporada 2026` | `Elimina Caimanes de temporada 2026`\n"
                + "**Jugadores:** `Crea bateador Juan en equipo Tigres temporada 2026`\n"
                + "**Partidos:** `Crea partido Tigres vs Caimanes temporada 2026 marcador 5-3`\n"
                + "**Estadios:** `Crea estadio Tomado temporada 2026 ubicación Cartagena`";
    }

    private boolean esAccionAdmin(String lower) {
        return esModificacionDatos(lower) || tieneVerboCrear(lower)
                || lower.contains("listar") || lower.contains("lista ") || lower.contains("muestra");
    }

    private boolean esEliminarEquipo(String lower, String mensaje) {
        if (lower.contains("partido") || lower.contains("estadio")
                || lower.contains("bateador") || lower.contains("lanzador") || lower.contains("jugador")) {
            return false;
        }
        if (lower.contains("temporada") && !lower.contains("equipo")
                && extraerNombreEquipoEliminar(mensaje) == null) {
            return false;
        }
        boolean verbo = lower.contains("elimina") || lower.contains("eliminar")
                || lower.contains("borra") || lower.contains("borrar")
                || lower.contains("quita") || lower.contains("quitar")
                || lower.contains("delete");
        if (!verbo) {
            return false;
        }
        return lower.contains("equipo") || extraerNombreEquipoEliminar(mensaje) != null
                || lower.contains("temporada");
    }

    private boolean esEditarEquipo(String lower, String mensaje) {
        if (lower.contains("partido") || lower.contains("estadio")
                || lower.contains("bateador") || lower.contains("lanzador") || lower.contains("jugador")) {
            return false;
        }
        if (lower.contains("temporada") && !lower.contains("equipo")
                && extraerNombreEquipoEditar(mensaje) == null) {
            return false;
        }
        boolean verbo = lower.contains("edita") || lower.contains("editar")
                || lower.contains("modifica") || lower.contains("modificar")
                || lower.contains("actualiza") || lower.contains("actualizar")
                || lower.contains("cambia") || lower.contains("cambiar")
                || lower.contains("renombra") || lower.contains("renombrar")
                || (lower.contains("ponle") && lower.contains("nombre"));
        if (!verbo) {
            return false;
        }
        return lower.contains("equipo") || extraerNombreEquipoEditar(mensaje) != null
                || lower.contains("temporada");
    }

    private boolean esModificacionDatos(String lower) {
        return lower.contains("elimina") || lower.contains("borra") || lower.contains("actualiza")
                || lower.contains("modifica") || lower.contains("editar") || lower.contains("edita");
    }

    private boolean esListarJugadores(String lower) {
        return (lower.contains("listar") || lower.contains("lista") || lower.contains("muestra"))
                && (lower.contains("jugador") || lower.contains("bateador") || lower.contains("lanzador"));
    }

    private boolean esListarPartidos(String lower) {
        return (lower.contains("listar") || lower.contains("lista") || lower.contains("muestra"))
                && lower.contains("partido");
    }

    private boolean esListarEstadios(String lower) {
        return (lower.contains("listar") || lower.contains("lista") || lower.contains("muestra"))
                && lower.contains("estadio");
    }

    private boolean esEliminarTemporada(String lower) {
        return (lower.contains("elimina") || lower.contains("borra"))
                && lower.contains("temporada") && !lower.contains("equipo")
                && !lower.contains("partido") && !lower.contains("estadio");
    }

    private boolean esEliminarEstadio(String lower) {
        return (lower.contains("elimina") || lower.contains("borra")) && lower.contains("estadio");
    }

    private boolean esEliminarPartido(String lower) {
        return (lower.contains("elimina") || lower.contains("borra")) && lower.contains("partido");
    }

    private boolean esEliminarJugador(String lower) {
        return (lower.contains("elimina") || lower.contains("borra"))
                && (lower.contains("bateador") || lower.contains("lanzador") || lower.contains("jugador"));
    }

    private boolean esEditarTemporada(String lower) {
        return (lower.contains("edita") || lower.contains("modifica"))
                && lower.contains("temporada") && !lower.contains("equipo")
                && !lower.contains("partido") && !lower.contains("estadio");
    }

    private boolean esEditarEstadio(String lower) {
        return (lower.contains("edita") || lower.contains("modifica")) && lower.contains("estadio");
    }

    private boolean esEditarPartido(String lower) {
        if (tieneVerboCrear(lower)) {
            return false;
        }
        boolean verboEditar = lower.contains("edita") || lower.contains("editar")
                || lower.contains("modifica") || lower.contains("modificar");
        return verboEditar && (lower.contains("partido") || lower.contains("marcador"));
    }

    private boolean esCrearJugador(String lower) {
        return tieneVerboCrear(lower)
                && (lower.contains("bateador") || lower.contains("lanzador") || lower.contains("jugador"));
    }

    private boolean esCrearPartido(String lower) {
        return tieneVerboCrear(lower) && lower.contains("partido");
    }

    private boolean esCrearEstadio(String lower) {
        return tieneVerboCrear(lower) && lower.contains("estadio");
    }

    private String extraerNombreEquipoDeFrase(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:equipo|del\\s+equipo|al\\s+equipo)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (m.find()) {
            return m.group(1).trim();
        }
        String[] vs = extraerEquiposVs(mensaje);
        if (vs != null) {
            return vs[0];
        }
        return extraerNombreEquipo(mensaje, mensaje.toLowerCase());
    }

    private String extraerNombreJugador(String mensaje) {
        Matcher bateador = Pattern.compile(
                "(?i)(?:bateador|lanzador|jugador)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ][A-Za-zÁÉÍÓÚáéíóúñÑ\\s]{1,40}?)(?:\\s+en|\\s+del|\\s+al|\\s+temporada|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (bateador.find()) {
            return bateador.group(1).trim();
        }
        Matcher elimina = Pattern.compile(
                "(?i)(?:elimina|borra)\\s+(?:bateador|lanzador|jugador)?\\s*([A-Za-zÁÉÍÓÚáéíóúñÑ][A-Za-zÁÉÍÓÚáéíóúñÑ\\s]{1,30}?)\\s+del",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (elimina.find()) {
            return elimina.group(1).trim();
        }
        return null;
    }

    private Integer extraerEdad(String mensaje) {
        Matcher m = Pattern.compile("(?i)edad\\s+(\\d{1,2})").matcher(mensaje);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    private String extraerPosicion(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)posici[oó]n\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{1,20})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        return m.find() ? m.group(1).trim() : null;
    }

    private String[] extraerEquiposVs(String mensaje) {
        Matcher conPartido = Pattern.compile(
                "(?i)(?:partido\\s+)?([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})\\s+(?:vs\\.?|contra)\\s+"
                        + "([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (conPartido.find()) {
            String local = conPartido.group(1).trim();
            String visitante = conPartido.group(2).trim();
            if (!esPalabraIgnorada(local) && !esPalabraIgnorada(visitante)) {
                return new String[]{local, visitante};
            }
        }
        return null;
    }

    private int[] extraerMarcador(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:marcador|resultado|score)(?:\\s+de)?\\s*(\\d+)\\s*[-–]\\s*(\\d+)")
                .matcher(mensaje);
        if (m.find()) {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        }
        Matcher suelto = Pattern.compile("(?i)(\\d+)\\s*[-–]\\s*(\\d+)").matcher(mensaje);
        if (suelto.find()) {
            return new int[]{Integer.parseInt(suelto.group(1)), Integer.parseInt(suelto.group(2))};
        }
        return null;
    }

    private String extraerNombreEstadio(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)estadio\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{1,35}?)(?:\\s+temporada|\\s+ubicaci|\\s+en\\s|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        return m.find() ? m.group(1).trim() : null;
    }

    private String extraerNombreEstadioCrear(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:crea|crear|agrega)\\s+estadio\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{1,35}?)(?:\\s+temporada|\\s+ubicaci|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (m.find()) {
            return m.group(1).trim();
        }
        return extraerNombreEstadio(mensaje);
    }

    private String extraerUbicacionEstadio(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)ubicaci[oó]n\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ][A-Za-zÁÉÍÓÚáéíóúñÑ\\s]{1,30}?)(?:\\s+temporada|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        return m.find() ? m.group(1).trim() : null;
    }

    private String extraerNuevoNombreEstadio(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:nombre|llamado)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{1,30}?)(?:\\s+ubicaci|\\s+temporada|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        return m.find() ? m.group(1).trim() : null;
    }

    private String extraerNombreTemporadaEditar(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:nombre|llamada?)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{2,50}?)(?:\\s+temporada|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        return m.find() ? m.group(1).trim() : null;
    }

    private String extraerNombreEquipoEditar(String mensaje) {
        Matcher enTemporada = Pattern.compile(
                "(?i)(?:edita|editar|modifica|modificar|actualiza|actualizar|cambia|cambiar|renombra)\\s+"
                        + "(.+?)\\s+(?:es\\s+)?en\\s+(?:la\\s+)?temporada",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (enTemporada.find()) {
            String nombre = enTemporada.group(1).trim();
            return esPalabraIgnorada(nombre) ? null : nombre;
        }
        Matcher simple = Pattern.compile(
                "(?i)(?:edita|editar|modifica|modificar|actualiza|cambia)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})\\s+en",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (simple.find()) {
            String nombre = simple.group(1).trim();
            return esPalabraIgnorada(nombre) ? null : nombre;
        }
        return null;
    }

    private CambiosEquipo extraerCambiosEquipo(String mensaje) {
        String nuevoNombre = null;
        String ciudad = null;
        Integer ganados = null;
        Integer perdidos = null;

        Matcher ponNombre = Pattern.compile(
                "(?i)(?:ponle|pon|poner|coloca)\\s+(?:el\\s+)?nombre\\s+(?:de\\s+|a\\s+|como\\s+)?([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (ponNombre.find()) {
            nuevoNombre = ponNombre.group(1).trim();
        }

        Matcher nombreDe = Pattern.compile(
                "(?i)nombre\\s+de\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})(?:\\s|$|y)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (nombreDe.find() && nuevoNombre == null) {
            nuevoNombre = nombreDe.group(1).trim();
        }

        Matcher renombra = Pattern.compile(
                "(?i)(?:renombra(?:r|lo)?|cambia(?:r)?\\s+el\\s+nombre)\\s+(?:a\\s+|como\\s+|por\\s+)?([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (renombra.find() && nuevoNombre == null) {
            nuevoNombre = renombra.group(1).trim();
        }

        Matcher renombraA = Pattern.compile(
                "(?i)nombre\\s+(?:de\\s+)?\\S+\\s+a\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})")
                .matcher(mensaje);
        if (renombraA.find() && nuevoNombre == null) {
            nuevoNombre = renombraA.group(1).trim();
        }

        Matcher nombreCampo = Pattern.compile(
                "(?i)(?:nombre|llamado)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})(?:\\s+ciudad|\\s+ganad|\\s+perd|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (nombreCampo.find() && nuevoNombre == null) {
            nuevoNombre = nombreCampo.group(1).trim();
        }

        Matcher ciudadM = Pattern.compile(
                "(?i)ciudad\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ][A-Za-zÁÉÍÓÚáéíóúñÑ\\s]{1,25}?)(?:\\s+ganad|\\s+perd|\\s+nombre|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (ciudadM.find()) {
            ciudad = ciudadM.group(1).trim();
        }

        Matcher ganadosM = Pattern.compile("(?i)(?:ganados|victorias|ganó|g)\\s*[:\\s]*(\\d+)").matcher(mensaje);
        if (ganadosM.find()) {
            ganados = Integer.parseInt(ganadosM.group(1));
        }

        Matcher perdidosM = Pattern.compile("(?i)(?:perdidos|derrotas|perdió|p)\\s*[:\\s]*(\\d+)").matcher(mensaje);
        if (perdidosM.find()) {
            perdidos = Integer.parseInt(perdidosM.group(1));
        }

        return new CambiosEquipo(nuevoNombre, ciudad, ganados, perdidos);
    }

    private record CambiosEquipo(String nuevoNombre, String ciudad, Integer ganados, Integer perdidos) {
        boolean tieneAlgunCambio() {
            return (nuevoNombre != null && !nuevoNombre.isBlank())
                    || (ciudad != null && !ciudad.isBlank())
                    || ganados != null || perdidos != null;
        }
    }

    private String extraerNombreEquipoEliminar(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)(?:elimina|eliminar|borra|borrar|quita|quitar)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})\\s+de",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (m.find()) {
            String nombre = m.group(1).trim();
            return esPalabraIgnorada(nombre) ? null : nombre;
        }
        Matcher prueba = Pattern.compile("(?i)(?:elimina|borra)\\s+(Prueba\\d*)\\b").matcher(mensaje);
        if (prueba.find()) {
            return prueba.group(1);
        }
        return null;
    }

    private boolean esCrearEquipo(String lower, String mensaje) {
        boolean verbo = tieneVerboCrear(lower);
        if (verbo && lower.contains("equipo")) {
            return true;
        }
        // "Crea Prueba3 en la temporada 2026" (sin palabra equipo)
        if (verbo && lower.contains("temporada")
                && Pattern.compile("(?i)crea(?:r)?\\s+\\S+\\s+en\\s+la\\s+temporada").matcher(mensaje).find()) {
            return true;
        }
        return false;
    }

    private boolean esCrearTemporada(String lower) {
        if (lower.contains("equipo") || lower.contains("partido") || lower.contains("estadio")
                || lower.contains("bateador") || lower.contains("lanzador") || lower.contains("jugador")) {
            return false;
        }
        boolean verbo = tieneVerboCrear(lower) || lower.contains("nueva");
        return verbo && lower.contains("temporada");
    }

    private boolean tieneVerboCrear(String lower) {
        return lower.contains("crear") || lower.contains("crea")
                || lower.contains("agregar") || lower.contains("agrega")
                || lower.contains("añadir") || lower.contains("añade")
                || lower.contains("registrar");
    }

    private String generarNombreEquipoAleatorio() {
        String[] nombres = {"Tigres", "Leones", "Caimanes", "Aguilas", "Toros", "Cartagena FC", "Bolivar"};
        String base = nombres[(int) (System.currentTimeMillis() % nombres.length)];
        return base + "-" + (System.currentTimeMillis() % 1000);
    }

    private boolean esListarEquipos(String lower) {
        return (lower.contains("listar") || lower.contains("lista") || lower.contains("muestra")
                || lower.contains("mostrar") || lower.contains("cuántos") || lower.contains("cuantos")
                || lower.contains("ver"))
                && lower.contains("equipo");
    }

    private boolean esListarTemporadas(String lower) {
        return (lower.contains("listar") || lower.contains("lista") || lower.contains("muestra"))
                && lower.contains("temporada");
    }

    private Integer extraerAnio(String mensaje) {
        Matcher m = Pattern.compile("\\b(20\\d{2})\\b").matcher(mensaje);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    private String extraerNombreEquipo(String mensaje, String lower) {
        if (lower.contains("azar") || lower.contains("aleatorio")) {
            return null;
        }
        Matcher enTemporada = Pattern.compile(
                "(?i)crea(?:r)?\\s+(?:el\\s+equipo\\s+)?([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})\\s+en\\s+la\\s+temporada",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (enTemporada.find()) {
            return limpiarNombreEquipo(enTemporada.group(1));
        }
        Matcher comillas = Pattern.compile("[\"']([^\"']+)[\"']").matcher(mensaje);
        if (comillas.find()) {
            return limpiarNombreEquipo(comillas.group(1));
        }
        Matcher llamado = Pattern.compile(
                "(?i)(?:llamado|nombre|denominado)\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{0,35})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (llamado.find()) {
            return limpiarNombreEquipo(llamado.group(1));
        }
        Matcher elEquipo = Pattern.compile(
                "(?i)equipo\\s+(?:llamado\\s+)?([A-Za-zÁÉÍÓÚáéíóúñÑ0-9][A-Za-zÁÉÍÓÚáéíóúñÑ0-9]{0,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (elEquipo.find()) {
            String nombre = limpiarNombreEquipo(elEquipo.group(1));
            if (nombre != null && !nombre.equalsIgnoreCase("al") && !nombre.equalsIgnoreCase("un")
                    && !nombre.equalsIgnoreCase("una")) {
                return nombre;
            }
        }
        Matcher prueba = Pattern.compile("(?i)\\b(Prueba\\d*)\\b").matcher(mensaje);
        if (prueba.find()) {
            return prueba.group(1);
        }
        Matcher palabraCapital = Pattern.compile(
                "\\b([A-ZÁÉÍÓÚ][a-záéíóúñA-ZÁÉÍÓÚÑ0-9]{2,25})\\b").matcher(mensaje);
        while (palabraCapital.find()) {
            String candidato = palabraCapital.group(1);
            if (!esPalabraIgnorada(candidato)) {
                return candidato;
            }
        }
        return null;
    }

    private String limpiarNombreEquipo(String nombre) {
        if (nombre == null) return null;
        nombre = nombre.trim()
                .replaceAll("(?i)\\s+en\\s+la\\s+temporada.*", "")
                .replaceAll("(?i)\\s+para\\s+la.*", "")
                .trim();
        return esPalabraIgnorada(nombre) ? null : nombre;
    }

    private boolean esPalabraIgnorada(String palabra) {
        if (palabra == null) return true;
        String p = palabra.toLowerCase();
        return p.equals("crear") || p.equals("crea") || p.equals("equipo") || p.equals("equipos")
                || p.equals("temporada") || p.equals("liga") || p.equals("beisbol")
                || p.equals("beisbot") || p.equals("un") || p.equals("una") || p.equals("en")
                || p.equals("el") || p.equals("la") || p.equals("de") || p.equals("del")
                || p.equals("nuevo") || p.equals("nueva") || p.equals("cartagena");
    }

    private String extraerCiudad(String mensaje) {
        Matcher m = Pattern.compile(
                "(?i)ciudad\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ\\s]{2,30})",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (m.find()) {
            return m.group(1).trim();
        }
        if (mensaje.toLowerCase().contains("cartagena")) {
            return "Cartagena";
        }
        return "Cartagena";
    }

    private String extraerNombreTemporada(String mensaje, int anio) {
        Matcher m = Pattern.compile(
                "(?i)temporada\\s+([A-Za-zÁÉÍÓÚáéíóúñÑ0-9\\s]{3,50}?)(?:\\s+" + anio + "|$)",
                Pattern.CASE_INSENSITIVE).matcher(mensaje);
        if (m.find()) {
            return m.group(1).trim();
        }
        return "Temporada " + anio;
    }

    private ToolCallbackProvider adminToolCallbacks() {
        ToolCallbackProvider javaTools = MethodToolCallbackProvider.builder()
                .toolObjects(beisBotAdminTools)
                .build();

        ToolCallbackProvider mcpTools = mcpToolCallbackProvider.getIfAvailable();
        if (mcpTools == null || mcpTools.getToolCallbacks().length == 0) {
            return javaTools;
        }

        return () -> {
            List<ToolCallback> all = new ArrayList<>();
            all.addAll(Arrays.asList(javaTools.getToolCallbacks()));
            all.addAll(Arrays.asList(mcpTools.getToolCallbacks()));
            return all.toArray(new ToolCallback[0]);
        };
    }

    public record ChatMessage(String role, String content) {}
}