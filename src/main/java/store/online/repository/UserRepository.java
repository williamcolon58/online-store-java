/*
 * 
 */
/**
 * Este repositorio es para el manejo de la autenticacion
 * de los usuarios utiliando una tabla hash en el archivo users.db
 * Cada registro de los usuarios mapea un nombre de usuario
 * para una contraseña hasheada (int).
 * Brinda metodos para crear, tener, quitar y actualizar usuarios.
 * <p>Este repositorio es bastate ligero y optimizado para
 * las busquedas instantaneas de los usuarios en la base de datos.
 * 
 * @author William
 */
package store.online.repository;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import store.online.db.DBTableMap;
import store.online.db.FixedSizeSerializer.FixedElementSerializer;
import store.online.db.FixedSizeSerializer.IntSerializer;
import store.online.db.FixedSizeSerializer.StringSerializer;
import store.online.db.HashFunction;
import store.online.entities.Schema.User;

/**
 * @author Alfredo
 */
@Repository
public class UserRepository {

	//Inicia el numero de los buckets en la tabla de hash.
	private final int INITIAL_BUCKETS = 4;

	//Esta es la ruta del archivo de la base de datos de los usuarios.
	private final Path USERS_DATABASE = Paths.get("data/users.db");

	//Esto es un constructor vacio de la clase UserRepository.
	public UserRepository() {

	}

	/**
	 * Open the disk-backed hash table (try-with-resources per operation).
	 * Key: fixed 32-byte UTF-8 string
	 * Val: 4-byte int (passwordHash)
	 */
	//Este es un serializer que trabaja con objetos de tipo User.
	private static final class UserSerializer implements FixedElementSerializer<User>{

		private final StringSerializer usernameSer = new StringSerializer(32);
		private final IntSerializer hashSer = new IntSerializer();

		@Override
		public int fixedSize(){
			return 36;
		}

		@Override
		public void write(MappedByteBuffer buf, int pos, User u){
			String uname = (u != null && u.username != null) ? u.username : "";
			usernameSer.write(buf, pos, uname);
			int hash = (u != null) ? u.passwordHash : 0;
			hashSer.write(buf, pos + 32, hash);
		}

		@Override
		public User read(MappedByteBuffer buf, int pos){
			User x = new User();
			x.username = usernameSer.read(buf, pos);
			x.passwordHash = hashSer.read(buf, pos + 32);
			return x;
		}
	}
	//Para este metodo  se abren los datos de la base de usuarios.
	private DBTableMap<String, Integer> open() throws IOException {
		StringSerializer keySer = new StringSerializer(32);
		IntSerializer valueSer = new IntSerializer();
		DBTableMap.EntrySerializer<String, Integer> entrySer = new DBTableMap.EntrySerializer<>(keySer, valueSer);
		HashFunction<String> hashFunc = new HashFunction<String>(){
			@Override
			public int hashCode(String key){
				return key.hashCode();
			}
		};
		return new DBTableMap<>(
			USERS_DATABASE,
			INITIAL_BUCKETS,
			entrySer,
			hashFunc
		); 
	}

	/**
	 * Gets a user by a given username.
	 * 
	 * @return Optional<User>
	 */
	//En este metodo obtenemos los usuarios por sus nombres.
	public Optional<User> getUser(String nuevoUsuario) {
		if(nuevoUsuario == null || nuevoUsuario.trim().isEmpty()){
			return Optional.empty(); 
		}
		try(var bdatos = open()){
			Integer hashGrd = bdatos.get(nuevoUsuario);
			if(hashGrd == null){
				return Optional.empty();
			}
			User otroUsuario = new User();
			otroUsuario.username = nuevoUsuario;
			otroUsuario.passwordHash = hashGrd;
			return Optional.of(otroUsuario);
		} catch (IOException ioe) {
			return Optional.empty();
		}
	}

	/**
	 * Creates a new user if username is not already in the table.
	 * 
	 * @return true on success, false if username exists or IO error.
	 */
	//Para este metodo creamos un nuevo usuario.
	public boolean createUser(User usuario) {
		if(usuario == null || usuario.username == null || usuario.username.trim().isEmpty()){
			return false; 
		}
		try(var bdatos = open()){
			if(bdatos.containsKey(usuario.username)){
				return false; 
			}
			bdatos.put(usuario.username, usuario.passwordHash);
			return true;
		} catch (IOException ioe) {
			return false;
		}
	}

	/**
	 * Deletes a user by a given username
	 * 
	 * @return true if deleted, false otherwise
	 */
	//Aqui se creo un metodo para quitar un usuario por su nombre.
	public boolean deleteUser(String nuevoUsuario) {
		if(nuevoUsuario == null || nuevoUsuario.trim().isEmpty()){
			return false; 
		}
		try(var bdatos = open()){
			return bdatos.remove(nuevoUsuario) != null;
		} catch (IOException ioe) {
			return false;
		}
	}

	/**
	 * Updates a user's password hash
	 * 
	 * @return true if updated, false otherwise
	 */
	//Para el siguiente metodo se realizo la actualizacion de contraseñas de cada usuario.
	public boolean updatePassword(String nuevoUsuario, int hashNuevo) {
		if(nuevoUsuario == null || nuevoUsuario.trim().isEmpty()){
			return false; 
		}
		try(var bdatos = open()){
			if(!bdatos.containsKey(nuevoUsuario)){
				return false; 
			}
			bdatos.put(nuevoUsuario, hashNuevo);
			return true;
		} catch (IOException ioe) {
			return false;
		}
	}
}
