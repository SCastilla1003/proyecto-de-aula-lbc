package com.ligabeisbolcartagena.main.service;

import com.ligabeisbolcartagena.main.model.Equipo;
import com.ligabeisbolcartagena.main.model.Estadio;
import com.ligabeisbolcartagena.main.model.JugadorBateador;
import com.ligabeisbolcartagena.main.model.JugadorLanzador;
import com.ligabeisbolcartagena.main.model.Partido;
import com.ligabeisbolcartagena.main.model.Temporada;
import com.ligabeisbolcartagena.main.repository.mongo.TemporadaRepository;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class BeisBotAdminTools {

    private final TemporadaRepository temporadaRepository;
    private final MongoTemplate mongoTemplate;

    public BeisBotAdminTools(TemporadaRepository temporadaRepository, MongoTemplate mongoTemplate) {
        this.temporadaRepository = temporadaRepository;
        this.mongoTemplate = mongoTemplate;
    }

    @Tool(description = "Lista todas las temporadas registradas con id, nombre y año")
    public String listarTemporadas() {
        return listarTemporadasInterno();
    }

    public String listarTemporadasInterno() {
        List<Temporada> temporadas = temporadaRepository.findAllByOrderByAnioAsc();
        if (temporadas.isEmpty()) {
            return "No hay temporadas en la base de datos.";
        }
        return temporadas.stream()
                .map(t -> String.format("- id=%s | %s | año=%d | equipos=%d",
                        t.getId(),
                        t.getNombreTemporada(),
                        t.getAnio(),
                        t.getEquiposParticipantes() != null ? t.getEquiposParticipantes().size() : 0))
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Lista los equipos de una temporada por año")
    public String listarEquiposPorAnio(
            @ToolParam(description = "Año de la temporada, por ejemplo 2025 o 2026") int anio) {
        return listarEquiposPorAnioInterno(anio);
    }

    public String listarEquiposPorAnioInterno(int anio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ".";
        }
        List<Equipo> equipos = temporada.getEquiposParticipantes();
        if (equipos == null || equipos.isEmpty()) {
            return "La temporada " + anio + " no tiene equipos registrados.";
        }
        return equipos.stream()
                .map(e -> String.format("- %s | %s | G:%d P:%d",
                        e.getNombre(),
                        e.getCiudad() != null ? e.getCiudad() : "sin ciudad",
                        e.getPartidosGanados(),
                        e.getPartidosPerdidos()))
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Crea una nueva temporada vacía en MongoDB")
    public String crearTemporada(
            @ToolParam(description = "Año de la temporada, ej 2026") int anio,
            @ToolParam(description = "Nombre de la temporada") String nombreTemporada) {
        return crearTemporadaInterno(anio, nombreTemporada);
    }

    public String crearTemporadaInterno(int anio, String nombreTemporada) {
        if (!temporadaRepository.findByAnio(anio).isEmpty()) {
            return "Ya existe una temporada para el año " + anio + ".";
        }
        Temporada t = new Temporada();
        t.setAnio(anio);
        t.setNombreTemporada(nombreTemporada);
        t.setEquiposParticipantes(new ArrayList<>());
        t.setPartidosJugados(new ArrayList<>());
        t.setEstadios(new ArrayList<>());
        t.setTotalPartidosJugados(0);
        temporadaRepository.save(t);
        return "Temporada creada: " + nombreTemporada + " (" + anio + "), id=" + t.getId();
    }

    @Tool(description = "Agrega un equipo a la temporada indicada por año")
    public String crearEquipoEnTemporada(
            @ToolParam(description = "Año de la temporada, ej 2026") int anio,
            @ToolParam(description = "Nombre del equipo") String nombreEquipo,
            @ToolParam(description = "Ciudad del equipo") String ciudad) {
        return crearEquipoEnTemporadaInterno(anio, nombreEquipo, ciudad);
    }

    public String crearEquipoEnTemporadaInterno(int anio, String nombreEquipo, String ciudad) {
        if (nombreEquipo == null || nombreEquipo.isBlank()) {
            return "Error: el nombre del equipo es obligatorio.";
        }
        final String nombreFinal = nombreEquipo.trim();

        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ". Crea la temporada primero.";
        }

        if (temporada.getEquiposParticipantes() != null) {
            boolean duplicado = temporada.getEquiposParticipantes().stream()
                    .anyMatch(e -> nombreFinal.equalsIgnoreCase(e.getNombre()));
            if (duplicado) {
                return "El equipo '" + nombreFinal + "' ya existe en la temporada " + anio + ".\n\n"
                        + "Equipos actuales:\n" + listarEquiposPorAnioInterno(anio);
            }
        }

        Equipo equipo = new Equipo();
        equipo.setNombre(nombreFinal);
        equipo.setCiudad(ciudad != null && !ciudad.isBlank() ? ciudad.trim() : "Cartagena");
        equipo.setPartidosGanados(0);
        equipo.setPartidosPerdidos(0);
        equipo.setBateadores(new ArrayList<>());
        equipo.setLanzadores(new ArrayList<>());

        Query query = new Query(Criteria.where("anio").is(anio));
        Update update = new Update().push("equiposParticipantes", equipo);
        var result = mongoTemplate.updateFirst(query, update, Temporada.class);

        if (result.getModifiedCount() == 0) {
            if (temporada.getEquiposParticipantes() == null) {
                temporada.setEquiposParticipantes(new ArrayList<>());
            }
            temporada.getEquiposParticipantes().add(equipo);
            temporadaRepository.save(temporada);
        }

        Temporada verificada = findTemporadaPorAnio(anio);
        int total = verificada.getEquiposParticipantes() != null
                ? verificada.getEquiposParticipantes().size() : 0;

        return "Equipo GUARDADO en MongoDB: " + nombreFinal + " | temporada " + anio
                + " (" + verificada.getNombreTemporada() + ") | total equipos: " + total
                + "\n\nEquipos en la BD:\n" + listarEquiposPorAnioInterno(anio);
    }

    @Tool(description = "Elimina un equipo de una temporada por año y nombre del equipo")
    public String eliminarEquipoEnTemporada(
            @ToolParam(description = "Año de la temporada") int anio,
            @ToolParam(description = "Nombre exacto del equipo a borrar") String nombreEquipo) {
        return eliminarEquipoEnTemporadaInterno(anio, nombreEquipo);
    }

    public String eliminarEquipoEnTemporadaInterno(int anio, String nombreEquipo) {
        if (nombreEquipo == null || nombreEquipo.isBlank()) {
            return "Error: indica el nombre del equipo a eliminar.";
        }
        final String nombreFinal = nombreEquipo.trim();

        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ".";
        }
        if (temporada.getEquiposParticipantes() == null || temporada.getEquiposParticipantes().isEmpty()) {
            return "La temporada " + anio + " no tiene equipos.";
        }

        int antes = temporada.getEquiposParticipantes().size();
        boolean removed = temporada.getEquiposParticipantes()
                .removeIf(e -> nombreFinal.equalsIgnoreCase(e.getNombre()));

        if (!removed) {
            return "No encontré el equipo '" + nombreFinal + "' en la temporada " + anio + ".\n\n"
                    + "Equipos actuales:\n" + listarEquiposPorAnioInterno(anio);
        }

        temporadaRepository.save(temporada);

        Temporada verificada = findTemporadaPorAnio(anio);
        int despues = verificada.getEquiposParticipantes() != null
                ? verificada.getEquiposParticipantes().size() : 0;

        return "Equipo ELIMINADO de MongoDB: " + nombreFinal + " | temporada " + anio
                + " | equipos antes: " + antes + " → ahora: " + despues
                + "\n\nRecarga la página (F5) para ver la tabla actualizada.\n\n"
                + "Equipos restantes:\n" + listarEquiposPorAnioInterno(anio);
    }

    @Tool(description = "Edita un equipo en una temporada: nombre, ciudad, victorias o derrotas")
    public String editarEquipoEnTemporada(
            @ToolParam(description = "Año de la temporada") int anio,
            @ToolParam(description = "Nombre actual del equipo") String nombreEquipo,
            @ToolParam(description = "Nuevo nombre (vacío si no cambia)") String nuevoNombre,
            @ToolParam(description = "Nueva ciudad (vacío si no cambia)") String nuevaCiudad,
            @ToolParam(description = "Partidos ganados (-1 si no cambia)") int partidosGanados,
            @ToolParam(description = "Partidos perdidos (-1 si no cambia)") int partidosPerdidos) {
        return editarEquipoEnTemporadaInterno(anio, nombreEquipo, nuevoNombre, nuevaCiudad,
                partidosGanados, partidosPerdidos);
    }

    public String editarEquipoEnTemporadaInterno(int anio, String nombreEquipo,
                                                  String nuevoNombre, String nuevaCiudad,
                                                  Integer partidosGanados, Integer partidosPerdidos) {
        if (nombreEquipo == null || nombreEquipo.isBlank()) {
            return "Error: indica el nombre del equipo a editar.";
        }
        final String nombreBuscar = nombreEquipo.trim();

        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ".";
        }

        Equipo equipo = temporada.getEquiposParticipantes() == null ? null
                : temporada.getEquiposParticipantes().stream()
                .filter(e -> nombreBuscar.equalsIgnoreCase(e.getNombre()))
                .findFirst()
                .orElse(null);

        if (equipo == null) {
            return "No encontré el equipo '" + nombreBuscar + "' en la temporada " + anio + ".\n\n"
                    + listarEquiposPorAnioInterno(anio);
        }

        StringBuilder cambios = new StringBuilder();

        if (nuevoNombre != null && !nuevoNombre.isBlank()
                && !nuevoNombre.equalsIgnoreCase(equipo.getNombre())) {
            equipo.setNombre(nuevoNombre.trim());
            cambios.append("nombre→").append(nuevoNombre.trim()).append("; ");
        }
        if (nuevaCiudad != null && !nuevaCiudad.isBlank()) {
            equipo.setCiudad(nuevaCiudad.trim());
            cambios.append("ciudad→").append(nuevaCiudad.trim()).append("; ");
        }
        if (partidosGanados != null && partidosGanados >= 0) {
            equipo.setPartidosGanados(partidosGanados);
            cambios.append("ganados→").append(partidosGanados).append("; ");
        }
        if (partidosPerdidos != null && partidosPerdidos >= 0) {
            equipo.setPartidosPerdidos(partidosPerdidos);
            cambios.append("perdidos→").append(partidosPerdidos).append("; ");
        }

        if (cambios.isEmpty()) {
            return "No indicaste cambios. Ejemplo: "
                    + "`Edita Prueba1 en la temporada 2026 ciudad Barranquilla` o "
                    + "`Edita Prueba1 en 2026 ganados 20 perdidos 2`";
        }

        temporadaRepository.save(temporada);

        return "Equipo ACTUALIZADO en MongoDB: " + nombreBuscar + " | temporada " + anio
                + "\nCambios: " + cambios
                + "\nRecarga la página (F5).\n\n"
                + "Estado actual:\n" + listarEquiposPorAnioInterno(anio);
    }

    // --- TEMPORADA: editar / eliminar ---

    @Tool(description = "Edita el nombre o año de una temporada")
    public String editarTemporada(
            @ToolParam(description = "Año actual de la temporada") int anio,
            @ToolParam(description = "Nuevo nombre (vacío si no cambia)") String nuevoNombre,
            @ToolParam(description = "Nuevo año (-1 si no cambia)") int nuevoAnio) {
        return editarTemporadaInterno(anio, nuevoNombre, nuevoAnio < 0 ? null : nuevoAnio);
    }

    public String editarTemporadaInterno(int anio, String nuevoNombre, Integer nuevoAnio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ".";
        }
        StringBuilder cambios = new StringBuilder();
        if (nuevoNombre != null && !nuevoNombre.isBlank()) {
            temporada.setNombreTemporada(nuevoNombre.trim());
            cambios.append("nombre→").append(nuevoNombre.trim()).append("; ");
        }
        if (nuevoAnio != null && nuevoAnio != anio) {
            if (!temporadaRepository.findByAnio(nuevoAnio).isEmpty()) {
                return "Ya existe otra temporada para el año " + nuevoAnio + ".";
            }
            temporada.setAnio(nuevoAnio);
            cambios.append("año→").append(nuevoAnio).append("; ");
        }
        if (cambios.isEmpty()) {
            return "Indica qué cambiar. Ejemplo: `Edita temporada 2026 nombre Liga LBC 2026`";
        }
        temporadaRepository.save(temporada);
        return "Temporada ACTUALIZADA en MongoDB. Cambios: " + cambios;
    }

    @Tool(description = "Elimina una temporada completa por año")
    public String eliminarTemporada(
            @ToolParam(description = "Año de la temporada a eliminar") int anio) {
        return eliminarTemporadaInterno(anio);
    }

    public String eliminarTemporadaInterno(int anio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada para el año " + anio + ".";
        }
        temporadaRepository.deleteById(temporada.getId());
        return "Temporada ELIMINADA de MongoDB: " + temporada.getNombreTemporada() + " (" + anio + "). Recarga F5.";
    }

    // --- JUGADORES ---

    @Tool(description = "Lista bateadores o lanzadores de un equipo en una temporada")
    public String listarJugadores(
            @ToolParam(description = "Año de la temporada") int anio,
            @ToolParam(description = "Nombre del equipo") String nombreEquipo,
            @ToolParam(description = "bateador, lanzador o todos") String tipo) {
        return listarJugadoresInterno(anio, nombreEquipo, tipo);
    }

    public String listarJugadoresInterno(int anio, String nombreEquipo, String tipo) {
        Equipo equipo = findEquipoEnTemporada(anio, nombreEquipo);
        if (equipo == null) {
            return "No encontré el equipo '" + nombreEquipo + "' en " + anio + ".\n"
                    + listarEquiposPorAnioInterno(anio);
        }
        String t = tipo != null ? tipo.toLowerCase() : "todos";
        StringBuilder sb = new StringBuilder();
        if (!t.contains("lanzador")) {
            List<JugadorBateador> bats = equipo.getBateadores();
            if (bats == null || bats.isEmpty()) {
                sb.append("Bateadores: (ninguno)\n");
            } else {
                sb.append("Bateadores:\n");
                bats.forEach(b -> sb.append(String.format("- %s | %s | edad %d\n",
                        b.getNombre(), b.getPosicion(), b.getEdad())));
            }
        }
        if (!t.contains("bateador")) {
            List<JugadorLanzador> lanz = equipo.getLanzadores();
            if (lanz == null || lanz.isEmpty()) {
                sb.append("Lanzadores: (ninguno)\n");
            } else {
                sb.append("Lanzadores:\n");
                lanz.forEach(l -> sb.append(String.format("- %s | %s | edad %d\n",
                        l.getNombre(), l.getPosicion(), l.getEdad())));
            }
        }
        return sb.toString().trim();
    }

    @Tool(description = "Agrega un bateador a un equipo en una temporada")
    public String crearBateador(
            @ToolParam(description = "Año de la temporada") int anio,
            @ToolParam(description = "Nombre del equipo") String nombreEquipo,
            @ToolParam(description = "Nombre del jugador") String nombreJugador,
            @ToolParam(description = "Edad (0 = default 20)") int edad,
            @ToolParam(description = "Posición (vacío = Utilidad)") String posicion) {
        return crearBateadorInterno(anio, nombreEquipo, nombreJugador,
                edad > 0 ? edad : null, posicion);
    }

    public String crearBateadorInterno(int anio, String nombreEquipo, String nombreJugador,
                                       Integer edad, String posicion) {
        if (nombreJugador == null || nombreJugador.isBlank()) {
            return "Error: indica el nombre del bateador.";
        }
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        Equipo equipo = findEquipoEnTemporada(temporada, nombreEquipo);
        if (equipo == null) {
            return "No encontré el equipo '" + nombreEquipo + "' en " + anio + ".";
        }
        if (equipo.getBateadores() == null) {
            equipo.setBateadores(new ArrayList<>());
        }
        boolean dup = equipo.getBateadores().stream()
                .anyMatch(b -> nombreJugador.equalsIgnoreCase(b.getNombre()));
        if (dup) {
            return "El bateador '" + nombreJugador + "' ya está en " + nombreEquipo + ".";
        }
        JugadorBateador b = new JugadorBateador();
        b.setNombre(nombreJugador.trim());
        b.setEdad(edad != null ? edad : 20);
        b.setPosicion(posicion != null && !posicion.isBlank() ? posicion.trim() : "Utilidad");
        b.setDerecho_zurdo("Derecho");
        equipo.getBateadores().add(b);
        temporadaRepository.save(temporada);
        return "Bateador GUARDADO en MongoDB: " + nombreJugador + " → equipo " + nombreEquipo
                + " | temporada " + anio + "\n" + listarJugadoresInterno(anio, nombreEquipo, "bateador");
    }

    @Tool(description = "Agrega un lanzador a un equipo en una temporada")
    public String crearLanzador(
            @ToolParam(description = "Año de la temporada") int anio,
            @ToolParam(description = "Nombre del equipo") String nombreEquipo,
            @ToolParam(description = "Nombre del jugador") String nombreJugador,
            @ToolParam(description = "Edad (0 = default 20)") int edad,
            @ToolParam(description = "Posición (vacío = Pitcher)") String posicion) {
        return crearLanzadorInterno(anio, nombreEquipo, nombreJugador,
                edad > 0 ? edad : null, posicion);
    }

    public String crearLanzadorInterno(int anio, String nombreEquipo, String nombreJugador,
                                       Integer edad, String posicion) {
        if (nombreJugador == null || nombreJugador.isBlank()) {
            return "Error: indica el nombre del lanzador.";
        }
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        Equipo equipo = findEquipoEnTemporada(temporada, nombreEquipo);
        if (equipo == null) {
            return "No encontré el equipo '" + nombreEquipo + "' en " + anio + ".";
        }
        if (equipo.getLanzadores() == null) {
            equipo.setLanzadores(new ArrayList<>());
        }
        boolean dup = equipo.getLanzadores().stream()
                .anyMatch(l -> nombreJugador.equalsIgnoreCase(l.getNombre()));
        if (dup) {
            return "El lanzador '" + nombreJugador + "' ya está en " + nombreEquipo + ".";
        }
        JugadorLanzador l = new JugadorLanzador();
        l.setNombre(nombreJugador.trim());
        l.setEdad(edad != null ? edad : 20);
        l.setPosicion(posicion != null && !posicion.isBlank() ? posicion.trim() : "Pitcher");
        l.setDerecho_zurdo("Derecho");
        equipo.getLanzadores().add(l);
        temporadaRepository.save(temporada);
        return "Lanzador GUARDADO en MongoDB: " + nombreJugador + " → equipo " + nombreEquipo
                + " | temporada " + anio + "\n" + listarJugadoresInterno(anio, nombreEquipo, "lanzador");
    }

    @Tool(description = "Elimina un bateador de un equipo por nombre")
    public String eliminarBateador(int anio, String nombreEquipo, String nombreJugador) {
        return eliminarBateadorInterno(anio, nombreEquipo, nombreJugador);
    }

    public String eliminarBateadorInterno(int anio, String nombreEquipo, String nombreJugador) {
        return eliminarJugador(anio, nombreEquipo, nombreJugador, true);
    }

    @Tool(description = "Elimina un lanzador de un equipo por nombre")
    public String eliminarLanzador(int anio, String nombreEquipo, String nombreJugador) {
        return eliminarLanzadorInterno(anio, nombreEquipo, nombreJugador);
    }

    public String eliminarLanzadorInterno(int anio, String nombreEquipo, String nombreJugador) {
        return eliminarJugador(anio, nombreEquipo, nombreJugador, false);
    }

    private String eliminarJugador(int anio, String nombreEquipo, String nombreJugador, boolean bateador) {
        if (nombreJugador == null || nombreJugador.isBlank()) {
            return "Error: indica el nombre del jugador.";
        }
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        Equipo equipo = findEquipoEnTemporada(temporada, nombreEquipo);
        if (equipo == null) {
            return "No encontré el equipo '" + nombreEquipo + "'.";
        }
        final String nombre = nombreJugador.trim();
        boolean removed;
        if (bateador) {
            if (equipo.getBateadores() == null) {
                return "El equipo no tiene bateadores.";
            }
            removed = equipo.getBateadores().removeIf(b -> nombre.equalsIgnoreCase(b.getNombre()));
        } else {
            if (equipo.getLanzadores() == null) {
                return "El equipo no tiene lanzadores.";
            }
            removed = equipo.getLanzadores().removeIf(l -> nombre.equalsIgnoreCase(l.getNombre()));
        }
        if (!removed) {
            return "No encontré al jugador '" + nombre + "' en " + nombreEquipo + ".";
        }
        temporadaRepository.save(temporada);
        String tipo = bateador ? "Bateador" : "Lanzador";
        return tipo + " ELIMINADO de MongoDB: " + nombre + " | equipo " + nombreEquipo
                + " | temporada " + anio;
    }

    // --- PARTIDOS ---

    @Tool(description = "Lista partidos de una temporada por año")
    public String listarPartidos(@ToolParam(description = "Año de la temporada") int anio) {
        return listarPartidosInterno(anio);
    }

    public String listarPartidosInterno(int anio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        List<Partido> partidos = temporada.getPartidosJugados();
        if (partidos == null || partidos.isEmpty()) {
            return "No hay partidos en la temporada " + anio + ".";
        }
        return partidos.stream()
                .map(p -> String.format("- %s vs %s | %d-%d | %s",
                        p.getNombreEquipoLocal(),
                        p.getNombreEquipoVisitante(),
                        p.getCarrerasEquipoLocal(),
                        p.getCarrerasEquipoVisitante(),
                        p.getFecha() != null ? p.getFecha() : "sin fecha"))
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Crea un partido entre dos equipos en una temporada")
    public String crearPartido(
            int anio, String equipoLocal, String equipoVisitante,
            int carrerasLocal, int carrerasVisitante, String nombreEstadio) {
        return crearPartidoInterno(anio, equipoLocal, equipoVisitante,
                carrerasLocal, carrerasVisitante, nombreEstadio);
    }

    public String crearPartidoInterno(int anio, String equipoLocal, String equipoVisitante,
                                      Integer carrerasLocal, Integer carrerasVisitante, String nombreEstadio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        if (equipoLocal == null || equipoVisitante == null) {
            return "Indica equipos local y visitante. Ejemplo: `Crea partido Tigres vs Caimanes temporada 2026 marcador 5-3`";
        }
        if (findEquipoEnTemporada(temporada, equipoLocal) == null) {
            return "No existe el equipo local '" + equipoLocal + "' en " + anio + ".";
        }
        if (findEquipoEnTemporada(temporada, equipoVisitante) == null) {
            return "No existe el equipo visitante '" + equipoVisitante + "' en " + anio + ".";
        }
        Partido partido = new Partido();
        partido.setId(UUID.randomUUID().toString());
        partido.setNombreEquipoLocal(equipoLocal.trim());
        partido.setNombreEquipoVisitante(equipoVisitante.trim());
        partido.setCarrerasEquipoLocal(carrerasLocal != null ? carrerasLocal : 0);
        partido.setCarrerasEquipoVisitante(carrerasVisitante != null ? carrerasVisitante : 0);
        partido.setFecha(LocalDate.now());
        partido.setHora(LocalTime.of(19, 0));
        partido.setInnings(9);
        partido.setInningActual(9);
        if (nombreEstadio != null && !nombreEstadio.isBlank() && temporada.getEstadios() != null) {
            temporada.getEstadios().stream()
                    .filter(e -> nombreEstadio.equalsIgnoreCase(e.getNombre()))
                    .findFirst()
                    .ifPresent(partido::setEstadio);
        }
        if (partido.getEstadio() == null) {
            Estadio porDefinir = new Estadio();
            porDefinir.setId(UUID.randomUUID().toString());
            porDefinir.setNombre("Por definir");
            porDefinir.setUbicacion("Cartagena");
            partido.setEstadio(porDefinir);
        }
        if (temporada.getPartidosJugados() == null) {
            temporada.setPartidosJugados(new ArrayList<>());
        }
        temporada.getPartidosJugados().add(partido);
        temporada.setTotalPartidosJugados(temporada.getPartidosJugados().size());
        temporadaRepository.save(temporada);
        return "Partido GUARDADO en MongoDB: " + equipoLocal + " " + partido.getCarrerasEquipoLocal()
                + "-" + partido.getCarrerasEquipoVisitante() + " " + equipoVisitante
                + " | temporada " + anio + "\n" + listarPartidosInterno(anio);
    }

    @Tool(description = "Edita el marcador de un partido existente")
    public String editarPartido(int anio, String equipoLocal, String equipoVisitante,
                                int carrerasLocal, int carrerasVisitante) {
        return editarPartidoInterno(anio, equipoLocal, equipoVisitante, carrerasLocal, carrerasVisitante);
    }

    public String editarPartidoInterno(int anio, String equipoLocal, String equipoVisitante,
                                         Integer carrerasLocal, Integer carrerasVisitante) {
        Partido partido = findPartido(anio, equipoLocal, equipoVisitante);
        if (partido == null) {
            return "No encontré el partido " + equipoLocal + " vs " + equipoVisitante + " en " + anio + ".\n"
                    + listarPartidosInterno(anio);
        }
        if (carrerasLocal != null) {
            partido.setCarrerasEquipoLocal(carrerasLocal);
        }
        if (carrerasVisitante != null) {
            partido.setCarrerasEquipoVisitante(carrerasVisitante);
        }
        temporadaRepository.save(findTemporadaPorAnio(anio));
        return "Partido ACTUALIZADO en MongoDB: " + equipoLocal + " " + partido.getCarrerasEquipoLocal()
                + "-" + partido.getCarrerasEquipoVisitante() + " " + equipoVisitante;
    }

    @Tool(description = "Elimina un partido por equipos local y visitante")
    public String eliminarPartido(int anio, String equipoLocal, String equipoVisitante) {
        return eliminarPartidoInterno(anio, equipoLocal, equipoVisitante);
    }

    public String eliminarPartidoInterno(int anio, String equipoLocal, String equipoVisitante) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        if (temporada.getPartidosJugados() == null) {
            return "No hay partidos en " + anio + ".";
        }
        boolean removed = temporada.getPartidosJugados().removeIf(p ->
                equipoLocal.equalsIgnoreCase(p.getNombreEquipoLocal())
                        && equipoVisitante.equalsIgnoreCase(p.getNombreEquipoVisitante()));
        if (!removed) {
            return "No encontré el partido " + equipoLocal + " vs " + equipoVisitante + ".";
        }
        temporada.setTotalPartidosJugados(temporada.getPartidosJugados().size());
        temporadaRepository.save(temporada);
        return "Partido ELIMINADO de MongoDB: " + equipoLocal + " vs " + equipoVisitante
                + " | temporada " + anio;
    }

    // --- ESTADIOS ---

    @Tool(description = "Lista estadios de una temporada")
    public String listarEstadios(int anio) {
        return listarEstadiosInterno(anio);
    }

    public String listarEstadiosInterno(int anio) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        List<Estadio> estadios = temporada.getEstadios();
        if (estadios == null || estadios.isEmpty()) {
            return "No hay estadios en la temporada " + anio + ".";
        }
        return estadios.stream()
                .map(e -> "- " + e.getNombre() + " | " + (e.getUbicacion() != null ? e.getUbicacion() : "sin ubicación"))
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Crea un estadio en una temporada")
    public String crearEstadio(int anio, String nombre, String ubicacion) {
        return crearEstadioInterno(anio, nombre, ubicacion);
    }

    public String crearEstadioInterno(int anio, String nombre, String ubicacion) {
        if (nombre == null || nombre.isBlank()) {
            return "Error: indica el nombre del estadio.";
        }
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        if (temporada.getEstadios() == null) {
            temporada.setEstadios(new ArrayList<>());
        }
        boolean dup = temporada.getEstadios().stream()
                .anyMatch(e -> nombre.equalsIgnoreCase(e.getNombre()));
        if (dup) {
            return "El estadio '" + nombre + "' ya existe en " + anio + ".";
        }
        Estadio estadio = new Estadio();
        estadio.setId(UUID.randomUUID().toString());
        estadio.setNombre(nombre.trim());
        estadio.setUbicacion(ubicacion != null && !ubicacion.isBlank() ? ubicacion.trim() : "Cartagena");
        temporada.getEstadios().add(estadio);
        temporadaRepository.save(temporada);
        return "Estadio GUARDADO en MongoDB: " + nombre + " | temporada " + anio
                + "\n" + listarEstadiosInterno(anio);
    }

    @Tool(description = "Edita nombre o ubicación de un estadio")
    public String editarEstadio(int anio, String nombreActual, String nuevoNombre, String ubicacion) {
        return editarEstadioInterno(anio, nombreActual, nuevoNombre, ubicacion);
    }

    public String editarEstadioInterno(int anio, String nombreActual, String nuevoNombre, String ubicacion) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        Estadio estadio = findEstadio(temporada, nombreActual);
        if (estadio == null) {
            return "No encontré el estadio '" + nombreActual + "'.\n" + listarEstadiosInterno(anio);
        }
        StringBuilder cambios = new StringBuilder();
        if (nuevoNombre != null && !nuevoNombre.isBlank()) {
            estadio.setNombre(nuevoNombre.trim());
            cambios.append("nombre→").append(nuevoNombre.trim()).append("; ");
        }
        if (ubicacion != null && !ubicacion.isBlank()) {
            estadio.setUbicacion(ubicacion.trim());
            cambios.append("ubicación→").append(ubicacion.trim()).append("; ");
        }
        if (cambios.isEmpty()) {
            return "Indica cambios. Ejemplo: `Edita estadio Tomado temporada 2026 ubicación Centro`";
        }
        temporadaRepository.save(temporada);
        return "Estadio ACTUALIZADO en MongoDB. Cambios: " + cambios;
    }

    @Tool(description = "Elimina un estadio de una temporada por nombre")
    public String eliminarEstadio(int anio, String nombre) {
        return eliminarEstadioInterno(anio, nombre);
    }

    public String eliminarEstadioInterno(int anio, String nombre) {
        Temporada temporada = findTemporadaPorAnio(anio);
        if (temporada == null) {
            return "No existe temporada " + anio + ".";
        }
        if (temporada.getEstadios() == null) {
            return "No hay estadios.";
        }
        boolean removed = temporada.getEstadios().removeIf(e -> nombre.equalsIgnoreCase(e.getNombre()));
        if (!removed) {
            return "No encontré el estadio '" + nombre + "'.";
        }
        temporadaRepository.save(temporada);
        return "Estadio ELIMINADO de MongoDB: " + nombre + " | temporada " + anio;
    }

    // --- Helpers ---

    private Equipo findEquipoEnTemporada(int anio, String nombreEquipo) {
        Temporada t = findTemporadaPorAnio(anio);
        return t == null ? null : findEquipoEnTemporada(t, nombreEquipo);
    }

    private Equipo findEquipoEnTemporada(Temporada temporada, String nombreEquipo) {
        if (nombreEquipo == null || temporada.getEquiposParticipantes() == null) {
            return null;
        }
        return temporada.getEquiposParticipantes().stream()
                .filter(e -> nombreEquipo.equalsIgnoreCase(e.getNombre()))
                .findFirst()
                .orElse(null);
    }

    private Partido findPartido(int anio, String local, String visitante) {
        Temporada t = findTemporadaPorAnio(anio);
        if (t == null || t.getPartidosJugados() == null) {
            return null;
        }
        return t.getPartidosJugados().stream()
                .filter(p -> local.equalsIgnoreCase(p.getNombreEquipoLocal())
                        && visitante.equalsIgnoreCase(p.getNombreEquipoVisitante()))
                .findFirst()
                .orElse(null);
    }

    private Estadio findEstadio(Temporada temporada, String nombre) {
        if (temporada.getEstadios() == null || nombre == null) {
            return null;
        }
        return temporada.getEstadios().stream()
                .filter(e -> nombre.equalsIgnoreCase(e.getNombre()))
                .findFirst()
                .orElse(null);
    }

    private Temporada findTemporadaPorAnio(int anio) {
        List<Temporada> list = temporadaRepository.findByAnio(anio);
        return list.isEmpty() ? null : list.get(0);
    }
}
