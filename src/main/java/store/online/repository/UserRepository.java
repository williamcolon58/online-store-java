/*
 * 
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

	private final int INITIAL_BUCKETS = 4;
	private final Path USERS_DATABASE = Paths.get("data/users.db");

	public UserRepository() {

	}

	/**
	 * Open the disk-backed hash table (try-with-resources per operation).
	 * Key: fixed 32-byte UTF-8 string
	 * Val: 4-byte int (passwordHash)
	 */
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
	public Optional<User> getUser(String username) {
		if(username == null || username.trim().isEmpty()){
			return Optional.empty(); 
		}
		try(var db = open()){
			Integer storedHash = db.get(username);
			if(storedHash == null){
				return Optional.empty();
			}
			User user = new User();
			user.username = username;
			user.passwordHash = storedHash;
			return Optional.of(user);
		} catch (IOException ioe) {
			return Optional.empty();
		}
	}

	/**
	 * Creates a new user if username is not already in the table.
	 * 
	 * @return true on success, false if username exists or IO error.
	 */
	public boolean createUser(User user) {
		if(user == null || user.username == null || user.username.trim().isEmpty()){
			return false; 
		}
		try(var db = open()){
			if(db.containsKey(user.username)){
				return false; 
			}
			db.put(user.username, user.passwordHash);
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
	public boolean deleteUser(String username) {
		if(username == null || username.trim().isEmpty()){
			return false; 
		}
		try(var db = open()){
			return db.remove(username) != null;
		} catch (IOException ioe) {
			return false;
		}
	}

	/**
	 * Updates a user's password hash
	 * 
	 * @return true if updated, false otherwise
	 */
	public boolean updatePassword(String username, int newHash) {
		if(username == null || username.trim().isEmpty()){
			return false; 
		}
		try(var db = open()){
			if(!db.containsKey(username)){
				return false; 
			}
			db.put(username, newHash);
			return true;
		} catch (IOException ioe) {
			return false;
		}
	}
}
